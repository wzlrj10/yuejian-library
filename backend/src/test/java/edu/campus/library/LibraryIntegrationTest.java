package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:library-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "library.admin-password=local-test-admin-only", "library.loan-limit=2", "library.registration-enabled=true"
})
@AutoConfigureMockMvc
class LibraryIntegrationTest {
    private static final AtomicInteger IDS = new AtomicInteger(310000);
    private static final String PASSWORD = "test-student-only";

    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired Catalog catalog;
    @Autowired Loans loans;
    @Autowired Editorial editorial;
    @Autowired LibrarySql sql;
    @Autowired RecommendationConversationStore conversationStore;

    @Test
    void recommendationHistoryIsPrivateIdempotentAndUsesLiveHoldings() throws Exception {
        var owner = account(Role.STUDENT);
        var other = account(Role.STUDENT);
        var clerk = account(Role.LIBRARIAN);
        var book = catalog.create(clerk.id(), input(category(clerk), "Conversation Atlas", null, 5, BookStatus.ACTIVE));
        var id = UUID.randomUUID();
        var request = UUID.randomUUID();
        String url = "/api/recommendations/conversations";
        String detail = url + "/" + id;
        String input = """
                {"requestId":"%s","expectedTurn":0,"query":"馆里有《Conversation Atlas》吗？","mode":"VECTOR_ONLY"}
                """.formatted(request);

        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(post(detail + "/turns").with(user(principal(owner))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.turn.number").value(1))
                .andExpect(jsonPath("$.turn.books[0].stockAvailable").value(5));
        mvc.perform(post(detail + "/turns").with(user(principal(owner))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.turn.number").value(1));
        mvc.perform(post(detail + "/turns").with(user(principal(owner))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input.replace("Atlas", "Other")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONVERSATION_REQUEST_REUSED"));
        mvc.perform(post(detail + "/turns").with(user(principal(owner))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input.replace("VECTOR_ONLY", "CHAT_ONLY")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONVERSATION_REQUEST_REUSED"));
        mvc.perform(post(detail + "/turns").with(user(principal(owner))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input.replace(request.toString(), UUID.randomUUID().toString())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONVERSATION_CHANGED"));
        mvc.perform(get(url).with(user(principal(owner)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString()));
        mvc.perform(get(url).with(user(principal(other)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(detail).with(user(principal(other)))).andExpect(status().isNotFound());
        mvc.perform(post(detail + "/turns").with(user(principal(other))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(input)).andExpect(status().isNotFound());
        mvc.perform(delete(detail).with(user(principal(other))).with(csrf())).andExpect(status().isNotFound());

        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 2, BookStatus.ACTIVE));
        mvc.perform(get(detail).with(user(principal(owner)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.turns.length()").value(1))
                .andExpect(jsonPath("$.turns[0].mode").value("VECTOR_ONLY"))
                .andExpect(jsonPath("$.turns[0].books[0].stockAvailable").value(2));
        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 2, BookStatus.ARCHIVED));
        mvc.perform(get(detail).with(user(principal(owner)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.turns[0].books[0].archived").value(true))
                .andExpect(jsonPath("$.turns[0].books[0].stockAvailable").doesNotExist());
        mvc.perform(delete(detail).with(user(principal(owner))).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(detail).with(user(principal(owner)))).andExpect(status().isNotFound());
        assertThat(sql.db.sql("SELECT COUNT(*) FROM recommendation_message WHERE conversation_id = :id")
                .param("id", id.toString()).query(Integer.class).single()).isZero();
    }

    @Test
    void directionClicksKeepOnlyUnexploredSiblingsAndUseTheOriginalTopic() {
        var owner = account(Role.STUDENT);
        var reader = principal(owner);
        var clerk = account(Role.LIBRARIAN);
        var memory = book(clerk, 5);
        var concurrency = book(clerk, 5);
        var performance = book(clerk, 5);
        var retrieval = mock(BookRecommendations.class);
        var conversations = new RecommendationConversations(conversationStore, retrieval, null, null);
        var id = UUID.randomUUID();
        var mode = BookRecommendations.Mode.VECTOR_ONLY;
        String topic = "我想学习进阶的Java知识";
        when(retrieval.recommend(eq(new BookRecommendations.Input(topic, null, false, mode)), any()))
                .thenReturn(BookRecommendations.Result.of(BookRecommendations.MatchMode.DISCOVERY,
                        List.of(direction(memory, "运行时内存"), direction(concurrency, "并发编程"),
                                direction(performance, "性能优化"))).withMode(mode));
        when(retrieval.recommendDirection(eq(new BookRecommendations.Input(topic + "，具体想了解运行时内存", null, false, mode)),
                any(), eq(topic), eq("运行时内存"), eq(memory.id())))
                .thenReturn(BookRecommendations.Result.of(List.of(BookRecommendations.Item.fromCatalog(memory))).withMode(mode));
        when(retrieval.recommendDirection(eq(new BookRecommendations.Input(topic + "，具体想了解并发编程", null, false, mode)),
                any(), eq(topic), eq("并发编程"), eq(concurrency.id())))
                .thenReturn(BookRecommendations.Result.of(List.of()).withMode(mode));

        var first = conversations.send(reader, id, new RecommendationConversations.Input(
                UUID.randomUUID(), 0, topic, null, false, false, mode));
        assertThat(first.directions()).containsExactly("运行时内存", "并发编程", "性能优化");

        var selection = new RecommendationConversations.Input(UUID.randomUUID(), 1, "运行时内存", null, false, true, mode);
        var second = conversations.send(reader, id, selection);
        assertThat(second.turn().refinement()).isTrue();
        assertThat(second.turn().books()).extracting(RecommendationConversations.Card::bookId).containsExactly(memory.id());
        assertThat(second.directions()).containsExactly("并发编程", "性能优化");
        assertThat(conversations.send(reader, id, selection)).isEqualTo(second);
        assertCode(() -> conversations.send(reader, id, new RecommendationConversations.Input(
                UUID.randomUUID(), 2, "运行时内存", null, false, true, mode)), "CONVERSATION_CHANGED");
        assertThat(conversations.detail(owner.id(), id, 2).directions()).isEmpty();
        assertThat(conversations.detail(owner.id(), id, null).directions()).isEqualTo(second.directions());

        var third = conversations.send(reader, id, new RecommendationConversations.Input(
                UUID.randomUUID(), 2, "并发编程", null, false, true, mode));
        assertThat(third.turn().books()).isEmpty();
        assertThat(third.directions()).containsExactly("性能优化");
        catalog.update(clerk.id(), performance.id(),
                input(performance.categoryId(), performance.title(), null, 5, BookStatus.ARCHIVED));
        assertThat(conversations.detail(owner.id(), id, null).directions()).isEmpty();
    }

    @Test
    void authDestinationPermissionsAndJwtRevocation() throws Exception {
        mvc.perform(get("/api/books")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/daily-picks")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/announcements")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").isString());
        var reader = account(Role.STUDENT);
        var clerk = account(Role.LIBRARIAN);
        mvc.perform(post("/api/auth/login").param("username", reader.loginName()).param("password", PASSWORD))
                .andExpect(status().isForbidden());
        var loggedIn = mvc.perform(post("/api/auth/login").with(csrf())
                        .param("username", reader.loginName()).param("password", PASSWORD)
                        .param("destination", "LOAN_ANALYSIS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextPath").value("/loan-analysis"))
                .andExpect(jsonPath("$.account.role").value("STUDENT"))
                .andReturn();
        assertThat(loggedIn.getRequest().getSession(false)).isNull();
        var token = loggedIn.getResponse().getCookie(LibraryJwt.COOKIE);
        assertThat(token.isHttpOnly()).isTrue();
        assertThat(token.getValue().split("[.]")).hasSize(3);
        mvc.perform(get("/api/books").cookie(token)).andExpect(status().isOk());
        mvc.perform(get("/api/books").cookie(new Cookie(LibraryJwt.COOKIE, "invalid.jwt.value")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/librarian/books").cookie(token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users").with(user(principal(clerk)))).andExpect(status().isForbidden());
        mvc.perform(get("/api/librarian/books").with(user(principal(admin())))).andExpect(status().isForbidden());
        mvc.perform(post("/api/recommendations").cookie(token).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"photography\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("RAG_NOT_AVAILABLE"));
        accounts.change(admin().id(), reader.id(), new AccountChange(null, AccountStatus.DISABLED));
        accounts.change(admin().id(), reader.id(), new AccountChange(null, AccountStatus.ENABLED));
        mvc.perform(get("/api/auth/me").cookie(token)).andExpect(status().isUnauthorized());
    }

    @Test
    void registrationIssuesStudentJwtAndLogoutRevokesIt() throws Exception {
        String login = String.valueOf(IDS.incrementAndGet());
        String payload = """
                {"loginName":"%s","displayName":"New Student","password":"%s","destination":"DAILY_PICKS"}
                """.formatted(login, PASSWORD);
        var token = mvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.account.role").value("STUDENT"))
                .andExpect(jsonPath("$.nextPath").value("/daily-picks"))
                .andReturn().getResponse().getCookie(LibraryJwt.COOKIE);
        mvc.perform(get("/api/auth/me").cookie(token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.loginName").value(login)).andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(post("/api/auth/logout").cookie(token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(token).with(csrf()))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge(LibraryJwt.COOKIE, 0));
        mvc.perform(get("/api/auth/me").cookie(token)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/register").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(payload.replace("\"destination\"", "\"role\":\"ADMIN\",\"destination\"")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changingOwnPasswordChecksCurrentPasswordAndRevokesAllTokens() throws Exception {
        var reader = account(Role.STUDENT);
        var first = login(reader.loginName(), PASSWORD);
        var other = login(reader.loginName(), PASSWORD);
        String url = "/api/auth/password";
        String newPassword = "reader-new-passphrase";
        String payload = passwordChange(PASSWORD, newPassword);
        mvc.perform(put(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(url).cookie(first).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(put(url).cookie(first).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(passwordChange("wrong-current-password", newPassword)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));
        mvc.perform(put(url).cookie(first).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(passwordChange(PASSWORD, "\u4e66".repeat(25))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_TOO_LONG"));
        mvc.perform(get("/api/auth/me").cookie(other)).andExpect(status().isOk());
        mvc.perform(put(url).cookie(first).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge(LibraryJwt.COOKIE, 0));
        mvc.perform(get("/api/auth/me").cookie(first)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(other)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", reader.loginName()).param("password", PASSWORD))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(login(reader.loginName(), newPassword)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(reader.id()));
        assertPasswordAudit(reader.id(), reader.id(), "PASSWORD_CHANGED");
    }

    @Test
    void onlyAdminCanResetOtherUsersAndDoesNotSeeCredentials() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = principal(account(Role.STUDENT));
        var previous = login(clerk.loginName(), PASSWORD);
        var previousWeb = login(clerk.loginName(), PASSWORD);
        var administrator = admin();
        var adminPrincipal = principal(administrator);
        String url = "/api/admin/users/{id}/password";
        String newPassword = "staff-reset-passphrase";
        String payload = "{\"newPassword\":\"" + newPassword + "\"}";
        for (var unprivileged : List.of(reader, principal(clerk))) {
            mvc.perform(put(url, clerk.id()).with(user(unprivileged)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(put(url, administrator.id()).with(user(adminPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ADMIN_PROTECTED"));
        mvc.perform(put(url, clerk.id()).with(user(adminPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"newPassword\":\"too short\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(url, clerk.id()).with(user(adminPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        mvc.perform(get("/api/auth/me").cookie(previous)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(previousWeb)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", clerk.loginName()).param("password", PASSWORD))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(login(clerk.loginName(), newPassword)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("LIBRARIAN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        assertPasswordAudit(administrator.id(), clerk.id(), "PASSWORD_RESET");
    }

    @Test
    void searchesByExactFuzzyIsbnAndCategoryWithoutLeakingArchivedItems() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var initial = input(category(clerk), "Atlas of Stars", "0-306-40615-2", 2, BookStatus.ACTIVE);
        var book = catalog.create(clerk.id(), initial);
        var other = catalog.create(clerk.id(), input(category(clerk), "Atlas of Oceans", null, 1, BookStatus.ACTIVE));
        var reader = principal(account(Role.STUDENT));
        mvc.perform(get("/api/books").with(user(reader)).param("q", "atlas of stars")
                        .param("field", "TITLE").param("mode", "EXACT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(book.id()));
        mvc.perform(get("/api/books").with(user(reader)).param("q", "Atlas")
                        .param("categoryId", String.valueOf(other.categoryId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(other.id()));
        mvc.perform(get("/api/books").with(user(reader)).param("q", "978-0-306-40615-7").param("field", "ISBN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(book.id()));
        mvc.perform(get("/api/books").with(user(reader)).param("q", "a%_t").param("field", "TITLE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), book.isbn(), 2, BookStatus.ARCHIVED));
        mvc.perform(get("/api/books/{id}", book.id()).with(user(reader))).andExpect(status().isNotFound());
        mvc.perform(get("/api/librarian/books/{id}", book.id()).with(user(principal(clerk))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"));
    }

    @Test
    void librarianCanAddActiveBooksThatReadersCanSearch() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = principal(account(Role.STUDENT));
        String title = "New accession " + IDS.incrementAndGet();
        String payload = """
                {"title":"%s","author":"A. Writer","categoryId":%d,"shelfLocation":"A-01","stockTotal":3,"status":"ACTIVE"}
                """.formatted(title, category(clerk));
        mvc.perform(post("/api/librarian/books").with(user(reader)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        String result = mvc.perform(post("/api/librarian/books").with(user(principal(clerk))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.stockAvailable").value(3))
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(result, "$.id");
        mvc.perform(get("/api/books").with(user(reader)).param("q", title).param("field", "TITLE").param("mode", "EXACT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id.intValue()));
    }

    @Test
    void catalogPaginationCountsOnlyMatchingVisibleBooks() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = principal(account(Role.STUDENT));
        long category = category(clerk);
        var first = catalog.create(clerk.id(), input(category, "Page match A", null, 5, BookStatus.ACTIVE));
        var second = catalog.create(clerk.id(), input(category, "Page match B", null, 5, BookStatus.ACTIVE));
        var last = catalog.create(clerk.id(), input(category, "Page match C", null, 5, BookStatus.ACTIVE));
        catalog.create(clerk.id(), input(category, "Page match draft", null, 5, BookStatus.ARCHIVED));
        catalog.create(clerk.id(), input(category, "Different title", null, 5, BookStatus.ACTIVE));
        catalog.create(clerk.id(), input(category(clerk), "Page match elsewhere", null, 5, BookStatus.ACTIVE));

        var search = get("/api/books").with(user(reader)).param("categoryId", Long.toString(category))
                .param("q", "Page match").param("field", "TITLE").param("size", "2");
        mvc.perform(search).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].id").value(last.id()))
                .andExpect(jsonPath("$.items[1].id").value(second.id())).andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/books").with(user(reader)).param("categoryId", Long.toString(category))
                        .param("q", "Page match").param("field", "TITLE").param("size", "2").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(first.id())).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/books").with(user(reader)).param("categoryId", Long.toString(category))
                        .param("q", "Page match").param("field", "TITLE").param("size", "2").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/books").with(user(reader)).param("categoryId", Long.toString(category))
                        .param("q", "Nonexistent title").param("field", "TITLE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalItems").value(0)).andExpect(jsonPath("$.totalPages").value(0));
        mvc.perform(get("/api/librarian/books").with(user(principal(clerk))).param("categoryId", Long.toString(category))
                        .param("q", "Page match").param("field", "TITLE").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(4));
    }

    @Test
    void readersSeeOnlyActivePicks() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = principal(account(Role.STUDENT));
        var book = book(clerk, 1);
        editorial.savePick(clerk.id(), editorial.today(), book.id(), new PickInput("Staff choice", 1));
        mvc.perform(get("/api/daily-picks").with(user(reader))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.bookId == " + book.id() + ")]").isNotEmpty());
        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 1, BookStatus.ARCHIVED));
        mvc.perform(get("/api/daily-picks").with(user(reader))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.bookId == " + book.id() + ")]").isEmpty());
    }

    @Test
    void adminAndLibrarianCanManageTheSameDatedPicks() throws Exception {
        var admin = principal(admin());
        var clerkAccount = account(Role.LIBRARIAN);
        var clerk = principal(clerkAccount);
        var reader = principal(account(Role.STUDENT));
        var book = book(clerkAccount, 1);
        String adminPicks = "/api/admin/daily-picks/" + editorial.today().plusDays(5);
        String clerkPicks = adminPicks.replace("/admin/", "/librarian/");
        String payload = """
                {"note":"Staff choice","sortOrder":1}
                """;
        mvc.perform(get(adminPicks).with(user(clerk))).andExpect(status().isForbidden());
        mvc.perform(get(clerkPicks).with(user(admin))).andExpect(status().isForbidden());
        for (String path : List.of(adminPicks, clerkPicks)) {
            mvc.perform(put(path + "/" + book.id()).with(user(reader)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(put(adminPicks + "/" + book.id()).with(user(admin)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isNoContent());
        mvc.perform(get(clerkPicks).with(user(clerk))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bookId").value(book.id())).andExpect(jsonPath("$[0].source").value("MANUAL"));
        mvc.perform(delete(clerkPicks + "/" + book.id()).with(user(clerk)).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(adminPicks).with(user(admin))).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void librarianCanEditPublishAndWithdrawAnnouncements() throws Exception {
        var clerk = principal(account(Role.LIBRARIAN));
        var reader = principal(account(Role.STUDENT));
        String url = "/api/librarian/announcements";
        String payload = """
                {"title":"Hours","body":"Until 8 pm.","published":false}
                """;
        mvc.perform(post(url).with(user(reader)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        String result = mvc.perform(post(url).with(user(clerk)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.publishedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(result, "$.id");
        String managed = url + "/" + id;
        String publicDetail = "/api/announcements/" + id;
        String match = "$.items[?(@.id == " + id + ")]";
        String publish = "{\"published\":true}";
        mvc.perform(get("/api/announcements").with(user(reader))).andExpect(jsonPath(match).isEmpty());
        mvc.perform(get(publicDetail).with(user(reader))).andExpect(status().isNotFound());
        for (var unauthorized : List.of(reader, principal(admin()))) {
            mvc.perform(patch(managed).with(user(unauthorized)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(publish))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(patch(managed).with(user(clerk)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishedAt").isString());
        mvc.perform(get("/api/announcements").with(user(reader))).andExpect(jsonPath(match).isNotEmpty());
        mvc.perform(put(managed).with(user(clerk)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated hours\",\"body\":\"Until 9 pm.\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishedAt").isString());
        mvc.perform(get(publicDetail).with(user(reader))).andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("Until 9 pm."));
        mvc.perform(patch(managed).with(user(clerk)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"published\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishedAt").doesNotExist())
                .andExpect(jsonPath("$.body").value("Until 9 pm."));
        mvc.perform(get("/api/announcements").with(user(reader))).andExpect(jsonPath(match).isEmpty());
        mvc.perform(get(publicDetail).with(user(reader))).andExpect(status().isNotFound());
        mvc.perform(get(url).with(user(clerk))).andExpect(jsonPath(match).isNotEmpty());
    }

    @Test
    void loansArePrivateAndRetriesDoNotChangeStockTwice() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = account(Role.STUDENT);
        var outsider = account(Role.STUDENT);
        var book = book(clerk, 2);
        var request = request(reader, book);
        var loan = loans.checkout(clerk.id(), request);
        assertThat(loans.checkout(clerk.id(), request).id()).isEqualTo(loan.id());
        assertCode(() -> loans.checkout(clerk.id(), request(reader, book)), "ALREADY_BORROWED");
        assertCode(() -> accounts.change(admin().id(), reader.id(), new AccountChange(Role.LIBRARIAN, null)),
                "ACCOUNT_HAS_OPEN_LOANS");
        assertCode(() -> catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 0,
                BookStatus.ACTIVE)), "STOCK_BELOW_BORROWED");
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(1);
        mvc.perform(get("/api/me/loans/{id}", loan.id()).with(user(principal(outsider))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/me/loans").with(user(principal(reader))).param("state", "BORROWED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(loan.id()));
        mvc.perform(get("/api/me/loans").with(user(principal(outsider))).param("state", "BORROWED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 2, BookStatus.ARCHIVED));
        accounts.change(admin().id(), reader.id(), new AccountChange(null, AccountStatus.DISABLED));
        assertThat(loans.returnBook(clerk.id(), loan.id()).state()).isEqualTo(LoanState.RETURNED);
        assertThat(loans.returnBook(clerk.id(), loan.id()).state()).isEqualTo(LoanState.RETURNED);
        assertThat(catalog.get(book.id(), true).stockAvailable()).isEqualTo(2);
        assertThat(sql.db.sql("SELECT COUNT(*) FROM audit_log WHERE target_type = 'LOAN' AND target_id = :id")
                .param("id", loan.id()).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void studentsBorrowForThemselvesFromBookDetailsAndClerksCanReturnIt() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = account(Role.STUDENT);
        var other = account(Role.STUDENT);
        var book = book(clerk, 2);
        var token = login(reader.loginName(), PASSWORD);
        String url = "/api/me/loans";
        String current = url + "/current/" + book.id();
        String payload = """
                {"bookId":%d,"checkoutRequestId":"%s"}
                """.formatted(book.id(), UUID.randomUUID());
        mvc.perform(get(current).cookie(token)).andExpect(status().isNoContent());
        mvc.perform(post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(url).with(user(principal(clerk))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isForbidden());
        mvc.perform(post(url).with(user(principal(admin()))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isForbidden());
        mvc.perform(post(url).cookie(token).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(url).cookie(token).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"studentId":%d,"bookId":%d,"checkoutRequestId":"%s"}
                                """.formatted(other.id(), book.id(), UUID.randomUUID())))
                .andExpect(status().isBadRequest());

        var result = mvc.perform(post(url).cookie(token).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.studentId").value(reader.id()))
                .andExpect(jsonPath("$.checkoutBy").value(reader.id()))
                .andExpect(jsonPath("$.state").value("BORROWED")).andExpect(jsonPath("$.dueAt").isString())
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(result, "$.id");
        mvc.perform(post(url).cookie(token).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.intValue()));
        mvc.perform(post(url).cookie(token).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bookId":%d,"checkoutRequestId":"%s"}
                                """.formatted(book.id(), UUID.randomUUID())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_BORROWED"));
        mvc.perform(get(current).with(user(principal(other)))).andExpect(status().isNoContent());
        mvc.perform(get(current).cookie(token)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.intValue()));
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(1);
        mvc.perform(post("/api/librarian/loans/{id}/return", id).with(user(principal(clerk))).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("RETURNED"));
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(2);
        mvc.perform(get(current).cookie(token)).andExpect(status().isNoContent());
    }

    @Test
    // MockMvc's csrf() helper replaces the filter's repository in the shared test context.
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    void csrfCookieSurvivesConsecutiveStudentActionsAfterSignIn() throws Exception {
        var reader = account(Role.STUDENT);
        var book = book(account(Role.LIBRARIAN), 1);
        var beforeLogin = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull())
                .andReturn().getResponse();
        var login = mvc.perform(post("/api/auth/login").cookie(beforeLogin.getCookie("XSRF-TOKEN"))
                        .header("X-XSRF-TOKEN", (String) JsonPath.read(beforeLogin.getContentAsString(), "$.token"))
                        .param("username", reader.loginName()).param("password", PASSWORD))
                .andExpect(status().isOk()).andExpect(cookie().maxAge("XSRF-TOKEN", 0)).andReturn().getResponse();
        var jwt = login.getCookie(LibraryJwt.COOKIE);
        var afterLogin = mvc.perform(get("/api/auth/csrf").cookie(jwt))
                .andExpect(status().isOk()).andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull())
                .andReturn().getResponse();
        var csrfCookie = afterLogin.getCookie("XSRF-TOKEN");
        assertThat(csrfCookie.getValue()).isNotBlank();
        String currentToken = JsonPath.read(afterLogin.getContentAsString(), "$.token");
        String staleToken = JsonPath.read(beforeLogin.getContentAsString(), "$.token");

        String payload = """
                {"bookId":%d,"checkoutRequestId":"%s"}
                """.formatted(book.id(), UUID.randomUUID());
        String path = "/api/me/loans";
        mvc.perform(post(path).cookie(jwt, csrfCookie).header("X-XSRF-TOKEN", staleToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(1);

        var issued = mvc.perform(post(path).cookie(jwt, csrfCookie).header("X-XSRF-TOKEN", currentToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("BORROWED"))
                .andExpect(cookie().doesNotExist("XSRF-TOKEN"))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull())
                .andReturn().getResponse();
        Number loanId = JsonPath.read(issued.getContentAsString(), "$.id");
        mvc.perform(post(path + "/{id}/return", loanId).cookie(jwt, csrfCookie).header("X-XSRF-TOKEN", currentToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("RETURNED"))
                .andExpect(cookie().doesNotExist("XSRF-TOKEN"));
        mvc.perform(post("/api/librarian/loans/{id}/return", loanId).cookie(jwt, csrfCookie)
                        .header("X-XSRF-TOKEN", currentToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(1);
    }

    @Test
    void studentsCanReturnOnlyTheirOwnLoansEvenWhenOverdueAndArchived() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = account(Role.STUDENT);
        var outsider = account(Role.STUDENT);
        var book = book(clerk, 2);
        var loan = loans.checkout(clerk.id(), request(reader, book));
        sql.db.sql("UPDATE loan SET due_at = :due, borrowed_at = :borrowed WHERE id = :id")
                .param("due", loan.borrowedAt().minusDays(1)).param("borrowed", loan.borrowedAt().minusDays(31))
                .param("id", loan.id()).update();
        catalog.update(clerk.id(), book.id(), input(book.categoryId(), book.title(), null, 2, BookStatus.ARCHIVED));
        assertThat(loans.get(loan.id(), reader.id()).state()).isEqualTo(LoanState.OVERDUE);
        var token = login(reader.loginName(), PASSWORD);
        String url = "/api/me/loans/" + loan.id() + "/return";
        mvc.perform(post(url).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post(url).with(user(principal(clerk))).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(url).with(user(principal(outsider))).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post(url).cookie(token)).andExpect(status().isForbidden());
        assertThat(catalog.get(book.id(), true).stockAvailable()).isEqualTo(1);

        String result = mvc.perform(post(url).cookie(token).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RETURNED"))
                .andExpect(jsonPath("$.returnedBy").value(reader.id()))
                .andReturn().getResponse().getContentAsString();
        String returnedAt = JsonPath.read(result, "$.returnedAt");
        mvc.perform(post(url).cookie(token).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.returnedAt").value(returnedAt));
        assertThat(catalog.get(book.id(), true).stockAvailable()).isEqualTo(2);
        mvc.perform(get("/api/me/loans").cookie(token).param("state", "RETURNED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(loan.id()));
    }

    @Test
    void concurrentStudentAndClerkReturnsRestoreStockOnce() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var reader = account(Role.STUDENT);
        var book = book(clerk, 1);
        var loan = loans.checkout(clerk.id(), request(reader, book));
        assertThat(race(() -> loans.returnOwnBook(reader.id(), loan.id()).state().name(),
                () -> loans.returnBook(clerk.id(), loan.id()).state().name())).containsExactly("RETURNED", "RETURNED");
        assertThat(catalog.get(book.id(), false).stockAvailable()).isEqualTo(1);
        assertThat(sql.db.sql("SELECT COUNT(*) FROM audit_log WHERE target_type = 'LOAN' AND target_id = :id AND action = 'RETURN'")
                .param("id", loan.id()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void concurrentLastCopyAndStudentLimit() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var first = account(Role.STUDENT);
        var second = account(Role.STUDENT);
        var last = book(clerk, 1);
        assertThat(race(() -> checkout(clerk, request(first, last)),
                () -> checkout(clerk, request(second, last)))).containsExactlyInAnyOrder("OK", "NO_STOCK");
        assertThat(catalog.get(last.id(), false).stockAvailable()).isZero();

        var reader = account(Role.STUDENT);
        loans.checkout(clerk.id(), request(reader, book(clerk, 1)));
        var a = book(clerk, 1);
        var b = book(clerk, 1);
        assertThat(race(() -> checkout(clerk, request(reader, a)),
                () -> checkout(clerk, request(reader, b)))).containsExactlyInAnyOrder("OK", "LOAN_LIMIT");
    }

    @Test
    void concurrentReuseOfRequestIdCannotCreateTwoLoans() throws Exception {
        var clerk = account(Role.LIBRARIAN);
        var a = book(clerk, 1);
        var b = book(clerk, 1);
        var key = UUID.randomUUID();
        var first = new Checkout(account(Role.STUDENT).id(), a.id(), key);
        var second = new Checkout(account(Role.STUDENT).id(), b.id(), key);
        assertThat(race(() -> checkout(clerk, first), () -> checkout(clerk, second)))
                .containsExactlyInAnyOrder("OK", "REQUEST_ID_REUSED");
        assertThat(catalog.get(a.id(), false).stockAvailable() + catalog.get(b.id(), false).stockAvailable())
                .isEqualTo(1);
    }

    @Test
    void overdueRecordsBlockCheckoutButCanBeReturned() {
        var clerk = account(Role.LIBRARIAN);
        var reader = account(Role.STUDENT);
        var loan = loans.checkout(clerk.id(), request(reader, book(clerk, 1)));
        sql.db.sql("UPDATE loan SET due_at = :due, borrowed_at = :borrowed WHERE id = :id")
                .param("due", loan.borrowedAt().minusDays(1)).param("borrowed", loan.borrowedAt().minusDays(31))
                .param("id", loan.id()).update();
        assertThat(loans.get(loan.id(), reader.id()).state()).isEqualTo(LoanState.OVERDUE);
        assertCode(() -> loans.checkout(clerk.id(), request(reader, book(clerk, 1))), "HAS_OVERDUE");
        assertThat(loans.returnBook(clerk.id(), loan.id()).state()).isEqualTo(LoanState.RETURNED);
    }

    private static List<String> race(Callable<String> first, Callable<String> second) throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { start.await(); return first.call(); });
            var b = pool.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private String checkout(AccountView clerk, Checkout request) {
        try {
            loans.checkout(clerk.id(), request);
            return "OK";
        } catch (ApiFailure failure) {
            return failure.code;
        }
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiFailure.class,
                error -> assertThat(error.code).isEqualTo(code));
    }

    private static Checkout request(AccountView reader, Book book) {
        return new Checkout(reader.id(), book.id(), UUID.randomUUID());
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .param("username", username).param("password", password))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(LibraryJwt.COOKIE);
    }

    private static String passwordChange(String currentPassword, String newPassword) {
        return "{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(currentPassword, newPassword);
    }

    private void assertPasswordAudit(long actor, long target, String action) {
        var entry = sql.db.sql("SELECT * FROM audit_log WHERE target_type = 'ACCOUNT' AND target_id = :id AND action = :action")
                .param("id", target).param("action", action).query(AuditEntry.class).single();
        assertThat(entry.actorId()).isEqualTo(actor);
        assertThat(entry.detail()).isNull();
    }

    private AccountView account(Role role) {
        String login = String.valueOf(IDS.incrementAndGet());
        return accounts.create(admin().id(), new NewAccount(login, "User " + login, PASSWORD, role));
    }

    private AccountView admin() {
        return accounts.byLogin("admin").orElseThrow().view();
    }

    private LibraryPrincipal principal(AccountView account) {
        return new LibraryPrincipal(accounts.byId(account.id()).orElseThrow());
    }

    private long category(AccountView clerk) {
        return catalog.createCategory(clerk.id(), new CategoryInput("Category " + IDS.incrementAndGet(), 0)).id();
    }

    private Book book(AccountView clerk, int size) {
        return catalog.create(clerk.id(), input(category(clerk), "Book " + IDS.incrementAndGet(), null, size, BookStatus.ACTIVE));
    }

    private static BookInput input(long category, String title, String isbn, int size, BookStatus status) {
        return new BookInput(category, isbn, title, "A. Writer", null, null, null, "A-01", size, status);
    }

    private static BookRecommendations.Item direction(Book book, String label) {
        return new BookRecommendations.Item(book.id(), book.categoryId(), book.title(), book.author(), book.coverPath(),
                book.stockAvailable(), null, null, null, null, label);
    }
}
