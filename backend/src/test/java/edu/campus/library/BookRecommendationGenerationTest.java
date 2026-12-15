package edu.campus.library;

import static edu.campus.library.BookRecommendations.EvidenceField.SUMMARY;
import static edu.campus.library.QwenEmbeddingClient.TextType.DOCUMENT;
import static edu.campus.library.QwenEmbeddingClient.TextType.QUERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:generation-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "library.admin-password=local-test-admin-only", "library.embedding.requests-per-minute=3"
})
@AutoConfigureMockMvc
class BookRecommendationGenerationTest {
    private static final String QUERY_TEXT = "想练习摄影构图";
    private static final String SUMMARY_TEXT = "通过练习学习画面组织。";
    private static final String REASON = "书中有画面组织练习，适合构图入门。";

    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired Catalog catalog;
    @Autowired LibrarySql sql;
    @Autowired BookEmbeddings index;
    @MockitoBean QwenEmbeddingClient embedding;
    @MockitoBean RecommendationGenerator generator;
    @MockitoBean Clock clock;
    private long actorId;
    private long categoryId;

    @BeforeEach
    void prepare() {
        when(clock.instant()).thenReturn(Instant.parse("2026-11-25T06:00:00Z"));
        sql.db.sql("DELETE FROM book").update();
        sql.db.sql("DELETE FROM book_category").update();
        actorId = accounts.byLogin("admin").orElseThrow().id();
        categoryId = catalog.createCategory(actorId, new CategoryInput("摄影", 0)).id();
        when(embedding.model()).thenReturn("test-embedding-model");
        when(embedding.dimensions()).thenReturn(2);
        when(embedding.embed(anyList(), eq(DOCUMENT))).thenAnswer(call -> {
            List<String> texts = call.getArgument(0);
            return texts.stream().map(text -> new float[]{1, 0}).toList();
        });
        when(embedding.embed(List.of(QUERY_TEXT), QUERY)).thenReturn(List.of(new float[]{1, 0}));
    }

    @Test
    void acceptsVerifiedCitationAndRejectsUnknownIdAndDuplicate() throws Exception {
        var first = add("摄影练习");
        for (int number = 2; number <= 9; number++) add("摄影书 " + number);
        assertThat(index.refresh(embedding).saved()).isEqualTo(9);
        when(generator.generate(eq(QUERY_TEXT), anyList())).thenAnswer(call -> {
            List<RecommendationGenerator.Candidate> candidates = call.getArgument(1);
            assertThat(candidates).hasSize(8);
            assertThat(candidates.get(0)).isEqualTo(
                    new RecommendationGenerator.Candidate(first.id(), first.title(), "作者", SUMMARY_TEXT, null));
            return List.of(answer(999999L, SUMMARY_TEXT), answer(first.id(), SUMMARY_TEXT), answer(first.id(), SUMMARY_TEXT));
        });
        search("citation", false).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(first.id()))
                .andExpect(jsonPath("$.items[0].reason").value(REASON))
                .andExpect(jsonPath("$.items[0].evidenceExcerpt").value(SUMMARY_TEXT))
                .andExpect(jsonPath("$.items[0].stockAvailable").value(2));
    }

    @Test
    void rejectsFabricatedCitationAndAcceptsExplicitNoMatch() throws Exception {
        var book = add("摄影练习");
        assertThat(index.refresh(embedding).saved()).isEqualTo(1);
        when(generator.generate(eq(QUERY_TEXT), anyList()))
                .thenReturn(List.of(answer(book.id(), "老师点评随书附赠。")))
                .thenReturn(List.of())
                .thenThrow(new RecommendationGenerator.Failure("Fixture failure"));
        search("invalid", false).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RAG_GENERATION_UNAVAILABLE"));
        search("invalid", false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_MATCH"));
        search("invalid", false).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RAG_GENERATION_UNAVAILABLE"));
        search("invalid", false).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RAG_RATE_LIMIT"));
    }

    @Test
    void refreshesStockAndDropsBooksThatBecomeUnavailableDuringGeneration() throws Exception {
        var archived = add("摄影构图");
        var borrowed = add("摄影技巧");
        var current = add("摄影练习");
        assertThat(index.refresh(embedding).saved()).isEqualTo(3);
        when(generator.generate(eq(QUERY_TEXT), anyList())).thenAnswer(call -> {
            catalog.update(actorId, archived.id(), book(archived.title(), BookStatus.ARCHIVED));
            sql.db.sql("UPDATE book SET stock_available = 0 WHERE id = :id").param("id", borrowed.id()).update();
            sql.db.sql("UPDATE book SET stock_available = 1 WHERE id = :id").param("id", current.id()).update();
            return List.of(answer(archived.id(), SUMMARY_TEXT), answer(borrowed.id(), SUMMARY_TEXT), answer(current.id(), SUMMARY_TEXT));
        });
        search("stock", true).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(current.id()))
                .andExpect(jsonPath("$.items[0].stockAvailable").value(1));
    }

    @Test
    void blocksNonReadingRequestsBeforeCallingModels() throws Exception {
        for (var example : List.of("请帮我还书", "查看我的借阅记录")) {
            mvc.perform(post("/api/recommendations").with(user("privacy").roles("STUDENT")).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"" + example + "\"}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RAG_USE_LOANS"));
        }
        mvc.perform(post("/api/recommendations").with(user("privacy").roles("STUDENT")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"邮箱 me@example.com，想学摄影\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RAG_PRIVATE_INPUT"));
        verifyNoInteractions(embedding, generator);
    }

    private ResultActions search(String account, boolean availableOnly) throws Exception {
        return mvc.perform(post("/api/recommendations").with(user(account).roles("STUDENT")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"" + QUERY_TEXT + "\",\"availableOnly\":" + availableOnly + "}"));
    }

    private Book add(String title) {
        return catalog.create(actorId, book(title, BookStatus.ACTIVE));
    }

    private BookInput book(String title, BookStatus status) {
        return new BookInput(categoryId, null, title, "作者", SUMMARY_TEXT, null, null, "A-01", 2, status);
    }

    private static RecommendationGenerator.Suggestion answer(long id, String evidence) {
        return new RecommendationGenerator.Suggestion(id, REASON, SUMMARY, evidence);
    }
}
