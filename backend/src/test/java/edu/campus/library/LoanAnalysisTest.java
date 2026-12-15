package edu.campus.library;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:analysis-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "library.admin-password=local-test-admin-only"
})
@AutoConfigureMockMvc
@Transactional
class LoanAnalysisTest {
    private static final Instant NOW = Instant.parse("2026-11-25T03:00:00Z");
    private static final String PASSWORD = "test-analysis-only";
    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired Catalog catalog;
    @Autowired Editorial editorial;
    @Autowired LibrarySql sql;
    @MockitoBean Clock clock;

    @BeforeEach
    void prepare() {
        when(clock.instant()).thenReturn(NOW);
        when(clock.withZone(any())).thenAnswer(request -> Clock.fixed(clock.instant(), request.getArgument(0)));
    }

    @Test
    void emptyReportIsRoleGatedAndHasZeroFilledDates() throws Exception {
        var admin = accounts.byLogin("admin").orElseThrow().view();
        mvc.perform(get("/api/loan-analysis")).andExpect(status().isUnauthorized());
        for (var account : List.of(admin, account("analysis-staff", Role.LIBRARIAN), account("410001", Role.STUDENT))) {
            mvc.perform(get("/api/loan-analysis").param("days", "7").with(user(principal(account))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.zone").value("Asia/Shanghai"))
                    .andExpect(jsonPath("$.borrowedTotal").value(0)).andExpect(jsonPath("$.returnedTotal").value(0))
                    .andExpect(jsonPath("$.trend.length()").value(7)).andExpect(jsonPath("$.trend[0].date").value("2026-11-19"))
                    .andExpect(jsonPath("$.popularBooks").isEmpty()).andExpect(jsonPath("$.categories").isEmpty());
        }
        mvc.perform(get("/api/loan-analysis").param("days", "365").with(user(principal(admin))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void trendsSeparateDatesAndRankOnlyVisibleBooksWithoutReaderDetails() throws Exception {
        var reader = account("410001", Role.STUDENT);
        var clerk = account("analysis-staff", Role.LIBRARIAN);
        long art = catalog.createCategory(clerk.id(), new CategoryInput("Art", 0)).id();
        long history = catalog.createCategory(clerk.id(), new CategoryInput("History", 0)).id();
        var visible = book(clerk.id(), art, "Visible Book", BookStatus.ACTIVE);
        var archived = book(clerk.id(), history, "Archived Book", BookStatus.ARCHIVED);
        loan(reader.id(), clerk.id(), visible.id(), "2026-11-18T16:00:00Z", "2026-11-24T16:05:00Z");
        loan(reader.id(), clerk.id(), visible.id(), "2026-11-25T01:00:00Z", null);
        loan(reader.id(), clerk.id(), archived.id(), "2026-11-24T15:59:00Z", null);
        loan(reader.id(), clerk.id(), visible.id(), "2026-11-18T15:59:00Z", "2026-11-20T05:00:00Z");
        mvc.perform(get("/api/loan-analysis").param("days", "7").with(user(principal(reader))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.borrowedTotal").value(3))
                .andExpect(jsonPath("$.returnedTotal").value(2))
                .andExpect(jsonPath("$.trend[0].borrowed").value(1))
                .andExpect(jsonPath("$.trend[1].returned").value(1))
                .andExpect(jsonPath("$.trend[5].borrowed").value(1))
                .andExpect(jsonPath("$.trend[6].date").value("2026-11-25"))
                .andExpect(jsonPath("$.trend[6].returned").value(1))
                .andExpect(jsonPath("$.popularBooks.length()").value(1))
                .andExpect(jsonPath("$.popularBooks[0].bookId").value(visible.id()))
                .andExpect(jsonPath("$.popularBooks[0].borrowCount").value(2))
                .andExpect(jsonPath("$.categories[1].borrowCount").value(1))
                .andExpect(jsonPath("$..studentId").isEmpty()).andExpect(jsonPath("$..checkoutBy").isEmpty());
        mvc.perform(get("/api/loan-analysis").with(user(principal(reader))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.trend.length()").value(30))
                .andExpect(jsonPath("$.borrowedTotal").value(4));
    }

    @Test
    void automaticPicksRankRecentLoansAndRequireAvailableStock() throws Exception {
        var reader = account("410001", Role.STUDENT);
        var clerk = account("analysis-staff", Role.LIBRARIAN);
        long category = catalog.createCategory(clerk.id(), new CategoryInput("Test picks", 0)).id();
        var first = book(clerk.id(), category, "Most borrowed", BookStatus.ACTIVE);
        var second = book(clerk.id(), category, "More recently borrowed", BookStatus.ACTIVE);
        var third = book(clerk.id(), category, "Less recently borrowed", BookStatus.ACTIVE);
        var older = book(clerk.id(), category, "Older loans only", BookStatus.ACTIVE);
        var archived = book(clerk.id(), category, "No longer listed", BookStatus.ARCHIVED);
        var unavailable = catalog.create(clerk.id(),
                new BookInput(category, null, "No copies", "Author", null, null, null, "A-01", 0, BookStatus.ACTIVE));
        var future = book(clerk.id(), category, "Future loan", BookStatus.ACTIVE);
        loan(reader.id(), clerk.id(), first.id(), "2026-10-26T16:00:00Z", "2026-11-01T16:00:00Z");
        loan(reader.id(), clerk.id(), first.id(), "2026-11-23T02:00:00Z", null);
        loan(reader.id(), clerk.id(), second.id(), "2026-11-25T02:00:00Z", null);
        loan(reader.id(), clerk.id(), third.id(), "2026-11-24T02:00:00Z", null);
        loan(reader.id(), clerk.id(), older.id(), "2026-10-26T15:59:59Z", "2026-11-01T16:00:00Z");
        loan(reader.id(), clerk.id(), archived.id(), "2026-11-25T02:00:00Z", null);
        loan(reader.id(), clerk.id(), unavailable.id(), "2026-11-24T02:00:00Z", null);
        loan(reader.id(), clerk.id(), future.id(), "2026-11-25T03:00:01Z", null);

        mvc.perform(get("/api/daily-picks").with(user(principal(reader))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].source").value("POPULAR")).andExpect(jsonPath("$[0].bookId").value(first.id()))
                .andExpect(jsonPath("$[0].borrowCount").value(2)).andExpect(jsonPath("$[1].bookId").value(second.id()))
                .andExpect(jsonPath("$[2].bookId").value(third.id())).andExpect(jsonPath("$..studentId").isEmpty());
    }

    @Test
    void coldStartPicksAreLimitedAndManualPicksOverrideThem() throws Exception {
        var reader = account("410001", Role.STUDENT);
        var clerk = account("analysis-staff", Role.LIBRARIAN);
        long category = catalog.createCategory(clerk.id(), new CategoryInput("Test picks", 0)).id();
        var manual = book(clerk.id(), category, "Scheduled book", BookStatus.ACTIVE);
        var request = get("/api/daily-picks").with(user(principal(reader)));
        for (int i = 0; i < 7; i++) book(clerk.id(), category, "Available book " + i, BookStatus.ACTIVE);
        book(clerk.id(), category, "Archived book", BookStatus.ARCHIVED);
        var date = LocalDate.of(2026, 11, 25);
        editorial.savePick(clerk.id(), date.plusDays(1), manual.id(), new PickInput("Tomorrow", 0));
        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[0].source").value("DISCOVERY")).andExpect(jsonPath("$[0].borrowCount").doesNotExist());
        loan(reader.id(), clerk.id(), manual.id(), "2026-11-25T02:00:00Z", null);
        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$[0].source").value("POPULAR"));
        editorial.savePick(clerk.id(), date, manual.id(), new PickInput("Staff selection", 0));
        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].source").value("MANUAL")).andExpect(jsonPath("$[0].bookId").value(manual.id()))
                .andExpect(jsonPath("$[0].note").value("Staff selection"));
        editorial.removePick(clerk.id(), date, manual.id());
        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$[0].source").value("POPULAR"));
    }

    @Test
    void jwtExpiresAtThirtyMinutes() throws Exception {
        var reader = account("410001", Role.STUDENT);
        var token = mvc.perform(post("/api/auth/login").with(csrf())
                        .param("username", reader.loginName()).param("password", PASSWORD))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(LibraryJwt.COOKIE);
        when(clock.instant()).thenReturn(NOW.plusSeconds(1799));
        mvc.perform(get("/api/loan-analysis").cookie(token)).andExpect(status().isOk());
        when(clock.instant()).thenReturn(NOW.plusSeconds(1800));
        mvc.perform(get("/api/loan-analysis").cookie(token)).andExpect(status().isUnauthorized());
    }

    private AccountView account(String login, Role role) {
        long admin = accounts.byLogin("admin").orElseThrow().id();
        return accounts.create(admin, new NewAccount(login, "Test Account", PASSWORD, role));
    }

    private LibraryPrincipal principal(AccountView account) {
        return new LibraryPrincipal(accounts.byId(account.id()).orElseThrow());
    }

    private Book book(long clerk, long category, String title, BookStatus status) {
        return catalog.create(clerk, new BookInput(category, null, title, "Author", null, null, null, "A-01", 4, status));
    }

    private void loan(long reader, long clerk, long book, String borrowed, String returned) {
        var start = OffsetDateTime.parse(borrowed);
        sql.db.sql("""
                INSERT INTO loan(student_id, book_id, checkout_by, checkout_request_id, borrowed_at, due_at,
                    returned_at, returned_by, active_book_id)
                VALUES (:reader, :book, :clerk, :req, :start, :due, :returned, :returnedBy, :activeBook)
                """).param("reader", reader).param("book", book).param("clerk", clerk).param("req", UUID.randomUUID())
                .param("start", start).param("due", start.plusDays(30))
                .param("returned", returned == null ? null : OffsetDateTime.parse(returned))
                .param("returnedBy", returned == null ? null : clerk).param("activeBook", returned == null ? book : null)
                .update();
    }
}
