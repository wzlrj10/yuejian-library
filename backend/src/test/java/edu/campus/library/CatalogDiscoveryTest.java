package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;

class CatalogDiscoveryTest {
    @Test
    void separatesOpenThemesFromSpecificRequestsAndUnclearSymptoms() {
        assertThat(CatalogDiscovery.intent("我想学习进阶的Java知识").topic()).isEqualTo("java");
        assertThat(CatalogDiscovery.intent("想了解摄影").topic()).isEqualTo("摄影");
        assertThat(CatalogDiscovery.intent("想了解中国历史有哪些方向").topic()).isEqualTo("中国历史");
        assertThat(CatalogDiscovery.intent("唐代科举").topic()).isNull();
        assertThat(CatalogDiscovery.intent("想读一本入门的中国通史").topic()).isNull();
        assertThat(CatalogDiscovery.intent("想学运动摄影怎么把人拍清楚").topic()).isNull();
        assertThat(CatalogDiscovery.intent("课程项目在我的电脑能跑，换台机器就不行").clarify()).isTrue();
        assertThat(CatalogDiscovery.intent("给我推荐几本书").clarify()).isTrue();
    }

    @Test
    void recognizesLongExplorationRequestsWithoutTreatingSpecificTasksAsBroad() {
        for (String query : List.of(
                "想从绘画作品开始理解不同艺术风格和审美变化，可以从哪些方向读？",
                "最近想读一些篇幅不长、可以分次读的中文作品，有哪些不同类型可以选？",
                "新闻里的统计图和平均数有时让人困惑，我想学会判断数据有没有误导，可以从哪几个方向入门？",
                "我想了解世界不同地区如何交流、迁徙和互相影响，历史可以从哪些角度读？",
                "我想理解广告和群体影响为什么会改变人的判断，有哪些心理学阅读方向？",
                "作为大学生，我想了解日常消费、储蓄和市场定价背后的经济学思路，可以怎么入门？",
                "我要做课程汇报，想把主要观点和材料组织得更清楚，有哪些表达与写作方法可以学？",
                "我刚开始跑步，想了解怎样坚持运动，以及跑步和身体、情绪有什么关系。",
                "准备第一次找技术实习，想同时了解职业方向和技术面试该怎么准备。")) {
            assertThat(CatalogDiscovery.isBroadExplorationRequest(query)).as(query).isTrue();
        }
        assertThat(CatalogDiscovery.isBroadExplorationRequest("我已经会写 Java，想学线程池、锁和 Java 内存模型，有什么进阶书？"))
                .isFalse();
        assertThat(CatalogDiscovery.isBroadExplorationRequest("想学运动摄影怎么把人拍清楚")).isFalse();
    }

    @Test
    void anUnlistedTopicDiscoversRelatedBooksAndClicksRequireCatalogEvidence() {
        String question = "想了解冷原子相关的知识";
        var topic = CatalogDiscovery.intent(question);
        assertThat(topic.topic()).isEqualTo("冷原子");
        var anchor = book(1, "冷原子实验", "光学研究。", "激光冷却；实验装置", 1, new float[]{0.47f, 0.883f, 0});
        var related = book(2, "囚禁单离子", "用激光冷却控制带电粒子，介绍实验装置。", "离子阱；真空系统", 1, new float[]{0.42f, 0.38f, 0.824f});
        var other = book(3, "量子测量", "用激光冷却研究量子现象，设计实验装置。", "光钟测量；相位估计", 1, new float[]{0.40f, 0.4f, -0.824f});
        var unrelated = book(4, "其他书", "不讲离子阱。", "其他内容", 2, new float[]{0.4f, 0, 0.92f});
        var books = List.of(anchor, related, other, unrelated);
        var vector = new float[]{1, 0, 0};
        var result = CatalogDiscovery.search(question, topic, vector, null, List.of(), books, null, null, 0.45);
        assertThat(result).extracting(m -> m.book().bookId()).containsExactly(1L, 2L, 3L);
        assertThat(CatalogDiscovery.focusedMatches("离子阱", vector, books, 2L)).extracting(m -> m.book().bookId())
                .containsExactly(2L);
    }

    @Test
    void nearbyBooksNeedEvidenceOfTheOriginalSubjectBeforeSuggestingTheirChapters() {
        String query = "想了解湿地生态";
        var intent = CatalogDiscovery.intent(query);
        var vector = new float[]{1, 0};
        var main = book(1, "湿地生态", "解释水文周期和栖息地保护。", "水文周期；栖息地保护", 0.52f);
        var related = book(2, "候鸟的栖息地", "讨论水文周期怎样影响迁徙。", "栖息地修复；生物多样性", 0.43f, 2);
        var adjacent = book(3, "观鸟摄影", "讲解拍鸟的对焦与曝光。适合对湿地生态感兴趣的读者。",
                "拍摄构图；栖息地修复", 0.48f);
        var books = List.of(main, adjacent, related);
        var baseline = BookRecommendations.rank(vector, books, 0.45);
        var planner = mock(RecommendationQueryPlanner.class);
        when(planner.explore(eq(query), anyList())).thenThrow(new RecommendationQueryPlanner.Failure("unavailable"));

        for (var mode : new RecommendationQueryPlanner[]{null, planner}) {
            var result = CatalogDiscovery.search(query, intent, vector, null, baseline, books, mode, null, 0.45);
            assertThat(result).extracting(m -> m.book().title()).containsExactly("湿地生态", "候鸟的栖息地");
        }
        verify(planner).explore(eq(query), anyList());
        var scoped = CatalogDiscovery.focusedScope(intent, vector, null, books, 0.45);
        assertThat(CatalogDiscovery.focusedMatches("栖息地修复", vector, scoped, 2L))
                .extracting(m -> m.book().title()).containsExactly("候鸟的栖息地");
    }

    @Test
    void independentlySupportedDirectionsRecoverBooksBelowTheOriginalThreshold() {
        var planner = mock(RecommendationQueryPlanner.class);
        var client = mock(QwenEmbeddingClient.class);
        String query = "想了解摄影有哪些方向";
        when(planner.explore(eq(query), anyList())).thenReturn(List.of(
                new RecommendationQueryPlanner.Direction(1L, "取景"),
                new RecommendationQueryPlanner.Direction(2L, "观看伦理"),
                new RecommendationQueryPlanner.Direction(4L, "容器部署")));
        var composition = book(1, "摄影构图", "从主体进入。", "取景；画面平衡", 0.1f);
        var criticism = book(2, "论摄影", "视觉文化批评。", "观看伦理", 1, new float[]{0.2f, -0.98f});
        var vague = book(3, "画画课", "画面平衡。", "线条", 0.38f);
        var deployment = book(4, "容器部署", "统一运行环境。", "容器部署；运行环境", 0.05f);
        var wrong = book(5, "摄影工具", "不介绍取景或画面平衡。", null, 0.30f);
        var results = CatalogDiscovery.search(query, CatalogDiscovery.intent(query), new float[]{1, 0}, null,
                List.of(), List.of(composition, criticism, vague, deployment, wrong), planner, client, 0.45);
        assertThat(results).extracting(m -> m.book().title()).containsExactly("论摄影", "摄影构图");
        assertThat(results).extracting(BookRecommendations.Match::direction).containsExactly("观看伦理", "取景");
        assertThat(results.get(1).evidence()).isEqualTo("取景");
        verifyNoInteractions(client);
    }

    @Test
    void broadDiscoveryAcceptsOnlyAnExactCatalogChapterFromAnExpandedCandidate() {
        String query = "准备第一次找技术实习，想同时了解职业方向和技术面试该怎么准备。";
        var career = new BookRecommendations.Match(
                book(1, "认识职业选择", "介绍职业规划。", "行业方向；岗位职责", 0.8f), 0.8);
        var interview = new BookRecommendations.Match(
                book(2, "技术面试准备", "介绍技术岗位面试。", "技术面试；算法题目", 0.7f), 0.7);
        var unrelated = new BookRecommendations.Match(
                book(3, "小说阅读", "介绍小说阅读。", "人物关系；叙事结构", 0.9f), 0.9);
        var planner = mock(RecommendationQueryPlanner.class);
        when(planner.explore(eq(query), anyList())).thenReturn(List.of(
                new RecommendationQueryPlanner.Direction(1L, "行业方向"),
                new RecommendationQueryPlanner.Direction(2L, "技术面试"),
                new RecommendationQueryPlanner.Direction(999L, "算法题目"))).thenReturn(List.of(
                new RecommendationQueryPlanner.Direction(1L, "行业方向"),
                new RecommendationQueryPlanner.Direction(2L, "技术面试准备")));

        var result = CatalogDiscovery.searchBroad(query, List.of(career, interview, unrelated), List.of(), planner);
        var forged = CatalogDiscovery.searchBroad(query, List.of(career, interview, unrelated), List.of(), planner);

        assertThat(result).extracting(match -> match.book().bookId()).containsExactly(1L, 2L);
        assertThat(result).extracting(BookRecommendations.Match::direction).containsExactly("行业方向", "技术面试");
        assertThat(result).allMatch(match -> match.field() == BookRecommendations.EvidenceField.TOC_SUMMARY);
        assertThat(forged).extracting(match -> match.book().bookId()).containsExactly(1L);

        var oneDirectionPlanner = mock(RecommendationQueryPlanner.class);
        when(oneDirectionPlanner.explore(eq(query), anyList()))
                .thenReturn(List.of(new RecommendationQueryPlanner.Direction(1L, "行业方向")));
        var filled = CatalogDiscovery.searchBroad(query, List.of(career, interview),
                List.of(new BookRecommendations.Match(interview.book(), interview.score(), "技术面试",
                        BookRecommendations.EvidenceField.TOC_SUMMARY, "技术面试")), oneDirectionPlanner);
        assertThat(filled).extracting(BookRecommendations.Match::direction).containsExactly("行业方向", "技术面试");
    }

    @Test
    void emptyOrUnsupportedChatPlanKeepsEveryLocalDirection() {
        String query = "想了解园艺";
        var vector = new float[]{1, 0, 0};
        var soil = book(1, "园艺土壤", "介绍园艺中的土质和排水。", "土质改良", 1, new float[]{0.66f, 0.75f, 0});
        var pruning = book(2, "园艺修剪", "介绍园艺中的枝条修剪。", "果树修剪", 1, new float[]{0.60f, 0, 0.8f});
        var unrelated = book(3, "生活散文", "讲饮食和生活。", "饮食与居住", 2, new float[]{0.53f, 0, -0.85f});
        var books = List.of(soil, pruning, unrelated);
        var intent = CatalogDiscovery.intent(query);
        var local = CatalogDiscovery.search(query, intent, vector, null, List.of(), books, null, null, 0.45);
        var planner = mock(RecommendationQueryPlanner.class);
        when(planner.explore(eq(query), anyList())).thenReturn(List.of()).thenReturn(List.of(
                new RecommendationQueryPlanner.Direction(3L, "饮食与居住"),
                new RecommendationQueryPlanner.Direction(1L, "编造术语")))
                .thenReturn(List.of(new RecommendationQueryPlanner.Direction(2L, "果树修剪")));

        assertThat(local).extracting(BookRecommendations.Match::direction).containsExactly("土质改良", "果树修剪");
        for (int request = 0; request < 3; request++) {
            assertThat(CatalogDiscovery.search(query, intent, vector, null, List.of(), books, planner, null, 0.45))
                    .containsExactlyElementsOf(local);
        }
    }

    @Test
    void groupsBooksWithDifferentChapterNamesWhenTheirContentTeachesTheSameDirection() {
        String query = "想了解摄影";
        var frame = book(1, "摄影构图", "摄影构图用主体、线条和视觉平衡安排画面。", "画面组织；视觉平衡",
                1, new float[]{0.65f, 0.76f, 0});
        var view = book(2, "摄影师的视界", "摄影构图用主体、线条和视觉平衡安排画面。", "画框与取景；视觉重量",
                1, new float[]{0.63f, 0.74f, 0.23f});
        var light = book(3, "摄影用光", "摄影中灯光怎样控制反射。", "摄影布光",
                1, new float[]{0.60f, -0.8f, 0});
        var result = CatalogDiscovery.search(query, CatalogDiscovery.intent(query), new float[]{1, 0, 0}, null,
                List.of(), List.of(frame, view, light), null, null, 0.45);
        assertThat(result).extracting(BookRecommendations.Match::direction).containsExactly("画面组织", "摄影布光");
    }

    @Test
    void checksLiteraryFormAndHistoricalCoverageAgainstBookContents() {
        var socialStudy = book(1, "村落社会", "介绍社会组织和家庭关系。", "熟人社会；家庭结构", 0.8f);
        var story = book(2, "乡村往事", "以乡村生活为题材的小说。", "童年叙事；人物命运", 0.6f);
        String literature = "想读乡土文学";
        assertThat(CatalogDiscovery.permits(literature, CatalogDiscovery.intent(literature), socialStudy)).isFalse();
        assertThat(CatalogDiscovery.permits(literature, CatalogDiscovery.intent(literature), story)).isTrue();
        String discipline = "我想了解天文学";
        var science = book(5, "观测宇宙", "讨论天文学和科学史。", "天体观测；行星", 0.6f);
        var fiction = book(6, "星际故事", "一部科幻小说。", "宇宙旅行", 0.6f);
        assertThat(CatalogDiscovery.permits(discipline, CatalogDiscovery.intent(discipline), science)).isTrue();
        assertThat(CatalogDiscovery.permits(discipline, CatalogDiscovery.intent(discipline), fiction)).isFalse();
        String fullSpan = "想找从史前到现代的通史";
        var ancient = book(3, "一部通史", "介绍古代文明。", "史前工具；古代社会", 0.9f);
        var both = book(4, "另一部通史", "跨时期的历史综述。", "史前文明；近现代政治", 0.6f);
        assertThat(CatalogDiscovery.permits(fullSpan, CatalogDiscovery.intent(fullSpan), ancient)).isFalse();
        assertThat(CatalogDiscovery.permits(fullSpan, CatalogDiscovery.intent(fullSpan), both)).isTrue();
    }

    @Test
    void keepsStrongSpecificResultsFastAndDoesNotFallBackToBeginnerBooks() {
        var planner = mock(RecommendationQueryPlanner.class);
        var client = mock(QwenEmbeddingClient.class);
        String precise = "想学Java线程池怎么设置";
        var concurrency = book(1, "并发进阶", "适合熟悉 Java 的读者。", "Java 线程池", 0.8f);
        var beginner = book(2, "Java 基础知识", "Java 基础语法。", null, 0.9f);
        var matches = List.of(new BookRecommendations.Match(concurrency, 0.8));
        assertThat(CatalogDiscovery.search(precise, CatalogDiscovery.intent(precise),
                new float[]{1, 0}, null, matches, List.of(concurrency), planner, client, 0.45))
                .extracting(BookRecommendations.Match::book).containsExactly(concurrency);
        verifyNoInteractions(planner, client);
        String advanced = "我想学习进阶的Java知识";
        assertThat(CatalogDiscovery.permits(advanced, CatalogDiscovery.intent(advanced), beginner)).isFalse();
        assertThat(CatalogDiscovery.permits(advanced, CatalogDiscovery.intent(advanced), concurrency)).isTrue();
        assertThat(CatalogDiscovery.permits("只要 APA 第七版官方手册",
                CatalogDiscovery.intent("只要 APA 第七版官方手册"), book(3, "如何写论文", "不是官方手册。", null, 0.8f))).isFalse();
    }

    @Test
    void doesNotConfuseABooksPrerequisitesWithAdvancedContent() {
        String advanced = "我想学习进阶的 Java 知识";
        var springIntro = book(1, "Spring Start Here", "面向掌握 Java 基础、刚接触 Spring 的读者。", "Spring 容器；依赖注入", 0.9f);
        var springPractice = book(2, "Spring Boot in Practice", "用 Java 搭建 Spring Boot 后端。适合学过 Java 基础的读者。",
                "REST 接口；数据访问", 0.8f);
        var springAdvanced = book(3, "Spring in Depth", "解释 Spring 容器如何解析 Bean 和处理事务。", "事务代理", 0.8f);
        var java = book(4, "Java Performance", "面向已经会写 Java 的开发者，分析运行停顿的成因。", "基准测试；GC 日志", 0.7f);
        var disguisedIntro = book(5, "服务开发", "面向掌握 Java 基础，刚接触服务开发的读者。",
                "接口开发；依赖注入", 0.8f);
        var intent = CatalogDiscovery.intent(advanced);
        assertThat(CatalogDiscovery.permits(advanced, intent, springIntro)).isFalse();
        assertThat(CatalogDiscovery.permits(advanced, intent, springPractice)).isFalse();
        assertThat(CatalogDiscovery.permits(advanced, intent, disguisedIntro)).isFalse();
        assertThat(CatalogDiscovery.permits(advanced, intent, java)).isTrue();
        assertThat(CatalogDiscovery.permits("想学习进阶的 Spring 知识", CatalogDiscovery.intent("想学习进阶的 Spring 知识"),
                springAdvanced)).isTrue();
        assertThat(CatalogDiscovery.permits("想学习 Spring 入门", CatalogDiscovery.intent("想学习 Spring 入门"), springIntro)).isTrue();
    }

    @Test
    void removesUndersupportedSecondaryResultsOnlyWhenPositiveEvidenceExists() {
        String query = "我做的海报版面很乱，想学排版里的对齐、对比和字体搭配";
        var adjacent = new BookRecommendations.Match(book(1, "摄影构图学", "取景和画面主体", "线条与对比", 0.6f), 0.6);
        var direct = new BookRecommendations.Match(book(2, "设计书", "适合做海报", "对齐；对比；字体搭配", 0.59f), 0.59);
        var alternate = new BookRecommendations.Match(book(3, "视觉设计", "讲版式平衡。", "网格与字距", 0.55f), 0.55);
        var results = CatalogDiscovery.requireConcreteEvidence(query, List.of(adjacent, direct, alternate));
        assertThat(results).extracting(match -> match.book().title()).containsExactly("设计书");
        assertThat(results.get(0).field()).isEqualTo(BookRecommendations.EvidenceField.TOC_SUMMARY);
        assertThat(CatalogDiscovery.requireConcreteEvidence(query, List.of(alternate, adjacent))).containsExactly(alternate, adjacent);
        assertThat(CatalogDiscovery.requireConcreteEvidence("想学对齐或字体搭配", List.of(adjacent, alternate)))
                .containsExactly(adjacent, alternate);
        assertThat(CatalogDiscovery.requireConcreteEvidence("想学对齐与字体搭配", List.of(adjacent, direct, alternate)))
                .extracting(match -> match.book().title()).containsExactly("设计书");
    }

    @Test
    void timeoutUsesCatalogChaptersWithoutPaddingWithAdjacentSubjects() {
        var planner = mock(RecommendationQueryPlanner.class);
        var client = mock(QwenEmbeddingClient.class);
        String query = "想了解统计学有哪些方向";
        var statistics = book(1, "读懂数据", "了解统计信息容易被误读的原因。", "样本偏差；统计图", 0.43f);
        var adjacent = book(2, "数学故事", "证明历程。", "数论；数学史", 0.83f, 2);
        when(planner.explore(eq(query), anyList())).thenThrow(new RecommendationQueryPlanner.Failure("simulated timeout"));
        var results = CatalogDiscovery.search(query, CatalogDiscovery.intent(query), new float[]{1, 0}, null,
                List.of(new BookRecommendations.Match(adjacent, 0.83)), List.of(statistics, adjacent), planner, client, 0.45);
        assertThat(results).extracting(m -> m.book().title()).containsExactly("读懂数据");
        assertThat(results.get(0).direction()).isEqualTo("样本偏差");
        verify(planner).explore(eq(query), anyList());
        verifyNoInteractions(client);
    }

    private static BookEmbeddings.IndexedBook book(long id, String title, String summary, String toc, float score) {
        return book(id, title, summary, toc, score, 1);
    }

    private static BookEmbeddings.IndexedBook book(long id, String title, String summary, String toc, float score, long category) {
        return book(id, title, summary, toc, category, new float[]{score, (float) Math.sqrt(1 - score * score)});
    }

    private static BookEmbeddings.IndexedBook book(long id, String title, String summary, String toc, long category, float[] vector) {
        return new BookEmbeddings.IndexedBook(id, category, "馆藏", 1, title, "作者", null, 1, summary, toc, BookEmbeddings.encode(vector));
    }
}
