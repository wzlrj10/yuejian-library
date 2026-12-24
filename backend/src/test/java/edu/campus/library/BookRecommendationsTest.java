package edu.campus.library;

import static edu.campus.library.QwenEmbeddingClient.TextType.DOCUMENT;
import static edu.campus.library.QwenEmbeddingClient.TextType.QUERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:recommendations-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "library.admin-password=local-test-admin-only"
})
@AutoConfigureMockMvc
@WithMockUser(roles = "STUDENT")
class BookRecommendationsTest {
    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired Catalog catalog;
    @Autowired LibrarySql sql;
    @Autowired BookEmbeddings index;
    @Autowired BookIndexJobs indexJobs;
    @MockitoBean QwenEmbeddingClient client;
    @MockitoBean RecommendationQueryPlanner planner;
    private long actorId;

    @BeforeEach
    void prepare() {
        sql.db.sql("DELETE FROM book").update();
        sql.db.sql("DELETE FROM book_category").update();
        actorId = accounts.byLogin("admin").orElseThrow().id();
        when(client.model()).thenReturn("test-embedding-model");
        when(client.dimensions()).thenReturn(2);
    }

    @Test
    void retrievesCurrentBooksWithEvidenceAndFilters() throws Exception {
        long art = catalog.createCategory(actorId, new CategoryInput("艺术", 0)).id();
        long science = catalog.createCategory(actorId, new CategoryInput("科学", 1)).id();
        var photo = add(art, "摄影构图学", "从取景和画面平衡入门。", null, 0, BookStatus.ACTIVE);
        var ways = add(art, "观看之道", null, "图像的复制与传播", 1, BookStatus.ACTIVE);
        var optics = add(science, "光学", "光与成像原理。", null, 2, BookStatus.ACTIVE);
        add(art, "资料待补", null, " ", 3, BookStatus.ACTIVE);
        add(art, "已下架", "摄影作品选。", null, 3, BookStatus.ARCHIVED);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            assertThat(texts).hasSize(3);
            assertThat(texts.get(0)).contains("书名：摄影构图学", "分类：艺术", "简介：从取景和画面平衡入门。");
            assertThat(texts.get(1)).contains("目录：图像的复制与传播");
            return List.of(new float[]{1, 0}, new float[]{0.6f, 0.8f}, new float[]{0, 1});
        });
        when(client.embed(anyList(), eq(QUERY))).thenReturn(List.of(new float[]{1, 0}));

        search("{\"query\":\"摄影入门\"}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RAG_INDEX_NOT_READY"));
        assertThat(index.refresh(client)).isEqualTo(new BookEmbeddings.IndexReport(4, 3, 0, 3, 0, 0, null));
        assertThat(index.refresh(client)).isEqualTo(new BookEmbeddings.IndexReport(4, 3, 3, 0, 0, 0, null));
        search("{\"query\":\"摄影入门\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MATCHES")).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].bookId").value(photo.id()))
                .andExpect(jsonPath("$.items[0].score").value(1.0))
                .andExpect(jsonPath("$.items[0].stockAvailable").value(0))
                .andExpect(jsonPath("$.items[0].evidenceExcerpt").value("从取景和画面平衡入门。"))
                .andExpect(jsonPath("$.items[1].bookId").value(ways.id()))
                .andExpect(jsonPath("$.items[1].evidenceField").value("TOC_SUMMARY"));
        search("{\"query\":\"摄影入门\",\"availableOnly\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].bookId").value(ways.id()));
        search("{\"query\":\"摄影入门\",\"categoryId\":" + science + "}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_MATCH")).andExpect(jsonPath("$.items").isEmpty());

        catalog.update(actorId, ways.id(), input(art, ways.title(), "修订简介", null, 1, BookStatus.ACTIVE));
        search("{\"query\":\"摄影入门\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].bookId").value(photo.id()));
        catalog.update(actorId, photo.id(), input(art, photo.title(), photo.summary(), null, 0, BookStatus.ARCHIVED));
        catalog.updateCategory(actorId, science, new CategoryInput("自然科学", 1));
        search("{\"query\":\"摄影入门\"}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RAG_INDEX_NOT_READY"));

        doReturn(List.of(new float[]{1, 0}, new float[]{0, 1})).when(client).embed(anyList(), eq(DOCUMENT));
        assertThat(index.refresh(client).saved()).isEqualTo(2);
        search("{\"query\":\"摄影入门\"}").andExpect(status().isOk()).andExpect(jsonPath("$.items[0].bookId").value(ways.id()))
                .andExpect(jsonPath("$.items[0].evidenceExcerpt").value("修订简介"));
        assertThat(index.candidates(BookEmbeddings.IndexProfile.of(client), science, false))
                .extracting(BookEmbeddings.IndexedBook::bookId).containsExactly(optics.id());
        when(client.embed(anyList(), eq(QUERY))).thenThrow(new QwenEmbeddingClient.Failure("Synthetic provider error."));
        search("{\"query\":\"摄影入门\"}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RAG_MODEL_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("Text embedding is temporarily unavailable."));
    }

    @Test
    void exactTitleUsesTheLiveCatalogAndNeverSubstitutesOtherBooks() throws Exception {
        long literature = catalog.createCategory(actorId, new CategoryInput("文学", 0)).id();
        long history = catalog.createCategory(actorId, new CategoryInput("历史与人文", 1)).id();
        var title = add(literature, "边城", "馆藏简介", null, 0, BookStatus.ACTIVE);
        add(literature, "边城研究", null, null, 2, BookStatus.ACTIVE);
        add(history, "菊与刀", null, null, 1, BookStatus.ACTIVE);
        add(history, "已下架", null, null, 1, BookStatus.ARCHIVED);

        search("""
                {"query":"馆里有《边城》吗？"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.matchMode").value("EXACT_TITLE"))
                .andExpect(jsonPath("$.status").value("MATCHES")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(title.id()))
                .andExpect(jsonPath("$.items[0].stockAvailable").value(0))
                .andExpect(jsonPath("$.items[0].score").isEmpty())
                .andExpect(jsonPath("$.items[0].evidenceExcerpt").value("馆藏简介"));

        for (String body : List.of(
                """
                {"query":"只想读《文化模式》，不要《菊与刀》。"}
                """,
                """
                {"query":"《已下架》有吗？"}
                """,
                """
                {"query":"《边城》","availableOnly":true}
                """,
                """
                {"query":"《边城》","categoryId":%d}
                """.formatted(history))) {
            search(body).andExpect(status().isOk()).andExpect(jsonPath("$.matchMode").value("EXACT_TITLE"))
                    .andExpect(jsonPath("$.status").value("NO_MATCH")).andExpect(jsonPath("$.items").isEmpty());
        }
        search("""
                {"query":"手机号：00000000000，馆里有《边城》吗？"}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RAG_PRIVATE_INPUT"));
        verifyNoInteractions(client);
        verifyNoInteractions(planner);
    }

    @Test
    @WithMockUser(username = "chat-catalog", roles = "STUDENT")
    void chatOnlyUsesLiveHoldingsWithoutAnIndexAndRejectsOutOfScopeIds() throws Exception {
        long art = catalog.createCategory(actorId, new CategoryInput("艺术", 0)).id();
        long tech = catalog.createCategory(actorId, new CategoryInput("技术", 1)).id();
        var book = add(art, "摄影构图", "用光与取景", null, 2, BookStatus.ACTIVE);
        var unavailable = add(art, "摄影技巧", "摄影构图", null, 0, BookStatus.ACTIVE);
        add(art, "摄影用光", "摄影构图", null, 2, BookStatus.ARCHIVED);
        add(tech, "数字影像", "摄影构图", null, 2, BookStatus.ACTIVE);
        String query = "想学摄影构图";
        var candidates = List.of(new RecommendationQueryPlanner.CatalogChoice(book.id(), book.title(), book.summary(), null));
        when(planner.selectBooks(query, candidates)).thenReturn(List.of(book.id())).thenReturn(List.of())
                .thenReturn(List.of(unavailable.id()));
        String body = """
                {"query":"%s","categoryId":%d,"availableOnly":true,"mode":"CHAT_ONLY"}
                """.formatted(query, art);
        mvc.perform(get("/api/recommendations/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.chatAvailable").value(true));
        search(body).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("CHAT_ONLY"))
                .andExpect(jsonPath("$.matchMode").value("CHAT_ONLY")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(book.id()))
                .andExpect(jsonPath("$.items[0].stockAvailable").value(2));
        search(body).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_MATCH"));
        search(body).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("RAG_CHAT_UNAVAILABLE"));
        verifyNoInteractions(client);
    }

    @Test
    @WithMockUser(username = "chat-supplement-advanced", roles = "STUDENT")
    void expandsOnlyAnUnmetAdvancedRequestAndKeepsCatalogConstraints() throws Exception {
        long tech = catalog.createCategory(actorId, new CategoryInput("计算机与技术", 0)).id();
        long other = catalog.createCategory(actorId, new CategoryInput("其他", 1)).id();
        var beginner = add(tech, "Java 基础知识", "Java 基础语法", null, 1, BookStatus.ACTIVE);
        var advanced = add(tech, "Java 并发进阶", "线程池和锁", null, 1, BookStatus.ACTIVE);
        add(tech, "Java 性能进阶", "并发性能分析", null, 0, BookStatus.ACTIVE);
        add(tech, "JavaScript 进阶", "并发任务编排", null, 1, BookStatus.ACTIVE);
        add(tech, "Java 调优进阶", "并发性能优化", null, 1, BookStatus.ARCHIVED);
        add(other, "Java 调度进阶", "并发任务调度", null, 1, BookStatus.ACTIVE);
        add(tech, "Java 密码学进阶", "密码学专题", null, 1, BookStatus.ACTIVE);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> text.contains(beginner.title()) ? new float[]{1, 0}
                    : text.contains("密码学") ? new float[]{0, 1} : new float[]{0.35f, 0.937f}).toList();
        });
        assertThat(index.refresh(client).saved()).isEqualTo(6);
        String query = "我想学习进阶的Java知识";
        String concrete = "已经掌握 Java 基础，想学 Java 线程池";
        String term = "Java 线程池 锁";
        when(client.embed(List.of("我想学Java"), QUERY)).thenReturn(List.of(new float[]{1, 0}));
        when(client.embed(List.of(concrete), QUERY)).thenReturn(List.of(new float[]{0.35f, 0.937f}));
        when(client.embed(List.of(query), QUERY)).thenReturn(List.of(new float[]{1, 0}));
        when(client.embed(List.of(term), QUERY)).thenReturn(List.of(new float[]{0.35f, 0.937f}));
        when(planner.expand(query)).thenReturn(List.of(query, "https://example.test", term))
                .thenThrow(new RecommendationQueryPlanner.Failure("Fixture timeout"));

        search("{\"query\":\"我想学Java\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].bookId").value(beginner.id()));
        search("{\"query\":\"" + concrete + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].bookId").value(advanced.id()));
        verifyNoInteractions(planner);
        String body = """
                {"query":"%s","categoryId":%d,"availableOnly":true}
                """.formatted(query, tech);
        search(body.replace("\"availableOnly\":true", "\"availableOnly\":true,\"mode\":\"VECTOR_ONLY\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("VECTOR_ONLY"))
                .andExpect(jsonPath("$.items[0].bookId").value(beginner.id()));
        verifyNoInteractions(planner);
        search(body.replace("\"availableOnly\":true", "\"availableOnly\":true,\"mode\":\"CHAT_ASSISTED\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("CHAT_ASSISTED")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(advanced.id()));
        verify(client).embed(List.of(term), QUERY);
        search(body).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].bookId").value(beginner.id()));
    }

    @Test
    @WithMockUser(username = "chat-supplement-art", roles = "STUDENT")
    void supportsSupplementSearchOutsideComputingWhenOriginalSearchFindsNothing() throws Exception {
        long art = catalog.createCategory(actorId, new CategoryInput("艺术", 0)).id();
        var story = add(art, "摄影叙事", "用系列照片讲故事。", "纪实摄影与组照编辑", 1, BookStatus.ACTIVE);
        String query = "我想让照片更有故事感";
        String term = "纪实摄影 视觉叙事 组照";
        when(client.embed(anyList(), eq(DOCUMENT))).thenReturn(List.of(new float[]{0.35f, 0.937f}));
        assertThat(index.refresh(client).saved()).isEqualTo(1);
        when(client.embed(List.of(query), QUERY)).thenReturn(List.of(new float[]{1, 0}));
        when(planner.expand(query)).thenReturn(List.of(term));
        when(client.embed(List.of(term), QUERY)).thenReturn(List.of(new float[]{0.35f, 0.937f}));

        search("{\"query\":\"" + query + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].bookId").value(story.id()));
    }

    @Test
    @WithMockUser(username = "broad-multigoal", roles = "STUDENT")
    void chatAssistedBroadSearchExpandsCandidatesAcrossEveryRequestedGoal() throws Exception {
        long tech = catalog.createCategory(actorId, new CategoryInput("职业与技术", 0)).id();
        var career = add(tech, "职业方向参考", "介绍行业方向和岗位职责。", "行业方向；岗位职责", 1, BookStatus.ACTIVE);
        var interview = add(tech, "技术面试准备", "介绍算法题目与技术面试。", "技术面试；算法题目", 1, BookStatus.ACTIVE);
        var unrelated = add(tech, "小说阅读", "介绍人物关系和叙事结构。", "人物关系；叙事结构", 1, BookStatus.ACTIVE);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> text.contains(career.title()) ? new float[]{1, 0}
                    : text.contains(interview.title()) ? new float[]{0, 1} : new float[]{0.8f, 0.6f}).toList();
        });
        assertThat(index.refresh(client).saved()).isEqualTo(3);

        String query = "准备第一次找技术实习，想同时了解职业方向和技术面试该怎么准备。";
        var expandedQueries = List.of("职业方向 行业岗位", "技术面试 算法题目");
        when(client.embed(List.of(query), QUERY)).thenReturn(List.of(new float[]{1, 0}));
        when(client.embed(expandedQueries, QUERY)).thenReturn(List.of(new float[]{1, 0}, new float[]{0, 1}));
        when(planner.expand(query)).thenReturn(expandedQueries);
        when(planner.explore(eq(query), anyList())).thenReturn(List.of(
                new RecommendationQueryPlanner.Direction(career.id(), "行业方向"),
                new RecommendationQueryPlanner.Direction(interview.id(), "技术面试"),
                new RecommendationQueryPlanner.Direction(unrelated.id(), "职业发展")));

        search("{\"query\":\"" + query + "\",\"mode\":\"VECTOR_ONLY\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("VECTOR_ONLY"))
                .andExpect(jsonPath("$.matchMode").value("SEMANTIC"));
        verifyNoInteractions(planner);

        search("{\"query\":\"" + query + "\",\"mode\":\"CHAT_ASSISTED\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("CHAT_ASSISTED"))
                .andExpect(jsonPath("$.matchMode").value("DISCOVERY"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].bookId").value(career.id()))
                .andExpect(jsonPath("$.items[0].direction").value("行业方向"))
                .andExpect(jsonPath("$.items[1].bookId").value(interview.id()))
                .andExpect(jsonPath("$.items[1].direction").value("技术面试"));
        verify(client).embed(expandedQueries, QUERY);
    }

    @Test
    void relatedBooksMentionedByTitleStillUseSemanticSearch() throws Exception {
        long literature = catalog.createCategory(actorId, new CategoryInput("文学", 0)).id();
        var reference = add(literature, "边城", "乡村故事", null, 1, BookStatus.ACTIVE);
        var related = add(literature, "城南旧事", "童年故事", null, 1, BookStatus.ACTIVE);
        when(client.embed(anyList(), eq(DOCUMENT))).thenReturn(List.of(new float[]{0, 1}, new float[]{1, 0}));
        assertThat(index.refresh(client).saved()).isEqualTo(2);
        String query = "想找类似《边城》的书。";
        when(client.embed(List.of(query), QUERY)).thenReturn(List.of(new float[]{1, 0}));

        search("""
                {"query":"%s"}
                """.formatted(query)).andExpect(status().isOk()).andExpect(jsonPath("$.matchMode").value("SEMANTIC"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(related.id()));
        verify(client).embed(List.of(query), QUERY);
    }

    @Test
    @WithMockUser(username = "java-beginner", roles = "STUDENT")
    void bothRetrievalModesReturnOnlyFoundationBooksForAnExplicitJavaBasicsRequest() throws Exception {
        long tech = catalog.createCategory(actorId, new CategoryInput("计算机与技术", 0)).id();
        var core = add(tech, "Java核心技术 卷 I：基础知识", "系统梳理 Java 语法、对象与类、继承和标准库。",
                "Java 基础语法；对象与类", 1, BookStatus.ACTIVE);
        var headFirst = add(tech, "Head First Java", "通过图解和小程序介绍 Java 的面向对象概念。",
                "Java 基础；类和对象", 1, BookStatus.ACTIVE);
        var jvm = add(tech, "深入理解Java虚拟机", "介绍 JVM 的垃圾收集。适合已经会写 Java 的学生，不是零基础语法入门。",
                "运行时内存；垃圾收集；类加载", 1, BookStatus.ACTIVE);
        add(tech, "Effective Java", "讲解怎样设计稳定的 Java API。适合已经熟悉 Java 语法的读者。",
                "创建与销毁对象；类与接口", 1, BookStatus.ACTIVE);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> text.contains(core.title()) || text.contains(headFirst.title())
                    ? new float[]{0.8f, 0.6f} : new float[]{1, 0}).toList();
        });
        when(client.embed(anyList(), eq(QUERY))).thenReturn(List.of(new float[]{1, 0}));
        assertThat(index.refresh(client).saved()).isEqualTo(4);

        for (var mode : List.of("VECTOR_ONLY", "CHAT_ASSISTED")) {
            for (String query : List.of("我想学习基础的Java知识", "我想学习Java基础知识")) {
                search("""
                        {"query":"%s","mode":"%s"}
                        """.formatted(query, mode)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.items.length()").value(2))
                        .andExpect(jsonPath("$.items[0].bookId").value(core.id()))
                        .andExpect(jsonPath("$.items[1].bookId").value(headFirst.id()));
            }
        }
        search("""
                {"query":"只找《深入理解Java虚拟机》","mode":"VECTOR_ONLY"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.matchMode").value("EXACT_TITLE"))
                .andExpect(jsonPath("$.items[0].bookId").value(jvm.id()));
        verifyNoInteractions(planner);
    }

    @Test
    @WithMockUser(username = "topic-regression", roles = "STUDENT")
    void explicitTopicsRequireCatalogEvidenceBeforeRankingAndCanReturnNoMatch() throws Exception {
        long tech = catalog.createCategory(actorId, new CategoryInput("计算机与技术", 0)).id();
        long history = catalog.createCategory(actorId, new CategoryInput("历史与人文", 1)).id();
        long other = catalog.createCategory(actorId, new CategoryInput("其他", 2)).id();
        add(other, "文心", "适合想读中文写作入门的学生。", null, 1, BookStatus.ACTIVE);
        add(other, "时间简史", "介绍宇宙起源、时空和黑洞。", null, 1, BookStatus.ACTIVE);
        add(history, "全球通史", "梳理世界历史，不是中国通史。", null, 1, BookStatus.ACTIVE);
        add(tech, "深度学习入门：基于Python的理论与实现", "适合会写简单 Python 的学习者。", null, 1, BookStatus.ACTIVE);
        for (int n = 0; n < 5; n++) {
            add(tech, "编程专题 " + n, "以 Python 基础为前提，不介绍 Python 基础。需要具备编程经验。",
                    null, 1, BookStatus.ACTIVE);
        }
        var python = add(tech, "Python编程：从入门到实践", "先练基础语法、数据结构与函数。",
                "Python 基础；函数与类", 1, BookStatus.ACTIVE);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> text.contains(python.title()) ? new float[]{0.6f, 0.8f} : new float[]{1, 0}).toList();
        });
        when(client.embed(anyList(), eq(QUERY))).thenReturn(List.of(new float[]{1, 0}));
        assertThat(index.refresh(client).saved()).isEqualTo(10);

        for (String query : List.of("想找适合零基础学生的 Python 入门书。", "ＰＹＴＨＯＮ入门", "零基础学 Python",
                "我想学习Python的基础知识")) {
            search("""
                    {"query":"%s","availableOnly":true}
                    """.formatted(query)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].bookId").value(python.id()));
        }
        search("""
                {"query":"想读一本能入门的中国通史。"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_MATCH"));

        var survey = add(history, "中国历史概论", "概述中国各朝代的发展。", null, 1, BookStatus.ACTIVE);
        assertThat(index.refresh(client).saved()).isEqualTo(1);
        search("""
                {"query":"想读入门的中国通史","categoryId":%d,"availableOnly":true}
                """.formatted(history)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].bookId").value(survey.id()));
    }

    @Test
    void resumesFailedBatchAndCapsRecommendations() throws Exception {
        long category = catalog.createCategory(actorId, new CategoryInput("摄影", 0)).id();
        for (int number = 1; number <= 12; number++) {
            add(category, "摄影作品 " + number, "摄影入门", null, 1, BookStatus.ACTIVE);
        }
        search("{\"query\":\"ISBN：9780000000002\"}").andExpect(status().isBadRequest());
        search("{\"query\":\"学号 20260001，想学摄影\"}").andExpect(status().isBadRequest());
        search("{\"query\":\"摄影入门\",\"categoryId\":99999}").andExpect(status().isBadRequest());
        verifyNoInteractions(client);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            if (texts.size() == 2) throw new QwenEmbeddingClient.Failure("Synthetic provider error.");
            assertThat(texts).hasSize(QwenEmbeddingClient.BATCH_LIMIT);
            return texts.stream().map(text -> new float[]{1, 0}).toList();
        });
        assertThat(index.refresh(client)).isEqualTo(
                new BookEmbeddings.IndexReport(12, 12, 0, 10, 0, 2, "Synthetic provider error."));

        doReturn(List.of(new float[]{1, 0}, new float[]{1, 0})).when(client).embed(anyList(), eq(DOCUMENT));
        assertThat(index.refresh(client)).isEqualTo(new BookEmbeddings.IndexReport(12, 12, 10, 2, 0, 0, null));
        when(client.embed(anyList(), eq(QUERY))).thenReturn(List.of(new float[]{1, 0}));
        search("{\"query\":\"摄影入门\"}").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].title").value("摄影作品 1"));
    }

    @Test
    void limitsIndexManagementToLibrariansAndMergesDuplicateWork() throws Exception {
        long art = catalog.createCategory(actorId, new CategoryInput("艺术", 0)).id();
        var book = add(art, "摄影构图学", "摄影入门", null, 1, BookStatus.ACTIVE);
        String manage = "/api/librarian/books/" + book.id();
        var librarian = user("librarian").roles("LIBRARIAN");
        mvc.perform(get(manage + "/index-status")).andExpect(status().isForbidden());
        mvc.perform(post(manage + "/reindex").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(get(manage + "/index-status").with(librarian))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ELIGIBLE"));

        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(call -> {
            started.countDown();
            if (!finish.await(5, TimeUnit.SECONDS)) throw new QwenEmbeddingClient.Failure("Fixture timeout.");
            return List.of(new float[]{1, 0});
        });
        try {
            mvc.perform(post(manage + "/reindex").with(librarian).with(csrf()))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("QUEUED"));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            mvc.perform(post(manage + "/reindex").with(librarian).with(csrf()))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("QUEUED"));
        } finally {
            finish.countDown();
        }
        await().untilAsserted(() -> mvc.perform(get(manage + "/index-status").with(librarian))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("READY")));
        verify(client).embed(anyList(), eq(DOCUMENT));
        catalog.updateCategory(actorId, art, new CategoryInput("视觉艺术", 0));
        await().untilAsserted(() -> mvc.perform(get(manage + "/index-status").with(librarian))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("STALE")));
        catalog.update(actorId, book.id(), input(art, book.title(), book.summary(), null, 1, BookStatus.ARCHIVED));
        mvc.perform(post(manage + "/reindex").with(librarian).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RAG_BOOK_INELIGIBLE"));
    }

    @Test
    void backgroundCatchUpIndexesNewAndEditedBooks() {
        long category = catalog.createCategory(actorId, new CategoryInput("新专题", 0)).id();
        var book = add(category, "实验指南", null, "现场记录", 1, BookStatus.ACTIVE);
        add(category, "未上架指南", "全文", null, 1, BookStatus.ARCHIVED);
        var profile = BookEmbeddings.IndexProfile.of(client);
        when(client.embed(anyList(), eq(DOCUMENT))).thenAnswer(call -> {
            assertThat(call.<List<String>>getArgument(0)).hasSize(1);
            return List.of(new float[]{1, 0});
        });
        await().untilAsserted(() -> {
            indexJobs.catchUp();
            assertThat(index.status(profile, book.id())).isEqualTo(BookEmbeddings.IndexState.READY);
        });
        catalog.update(actorId, book.id(), input(category, book.title(), null, "设备标定", 1, BookStatus.ACTIVE));
        assertThat(index.status(profile, book.id())).isEqualTo(BookEmbeddings.IndexState.STALE);
        await().untilAsserted(() -> {
            indexJobs.catchUp();
            assertThat(index.candidates(profile, category, false)).extracting(BookEmbeddings.IndexedBook::tocSummary)
                    .containsExactly("设备标定");
        });
    }

    private org.springframework.test.web.servlet.ResultActions search(String body) throws Exception {
        return mvc.perform(post("/api/recommendations").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Book add(long category, String title, String summary, String toc, int stock, BookStatus status) {
        return catalog.create(actorId, input(category, title, summary, toc, stock, status));
    }

    private static BookInput input(long category, String title, String summary, String toc, int stock, BookStatus status) {
        return new BookInput(category, null, title, "作者", summary, toc, null, "A-01", stock, status);
    }
}
