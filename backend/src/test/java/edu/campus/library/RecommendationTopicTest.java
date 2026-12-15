package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RecommendationTopicTest {
    @Test
    void doesNotTreatARequestedAlternativeOrAdvancedTopicAsAHardBeginnerRequirement() {
        var deepLearning = book("深度学习入门：基于Python的理论与实现", "适合会写简单 Python 的学习者。", null);
        assertThat(RecommendationTopic.evidenceFor("想用 Python 实现神经网络").test(deepLearning)).isTrue();
        assertThat(RecommendationTopic.evidenceFor("Python 入门或者深度学习都行").test(deepLearning)).isTrue();
        assertThat(RecommendationTopic.evidenceFor("不想要 Python 入门，想看神经网络").test(deepLearning)).isTrue();
    }

    @Test
    void recognizesPositiveScopeInTheDescriptionWithoutRequiringAnExactTitle() {
        var survey = book("历代纪事", "这是一部中国历代通史，适合初学者。", null);
        var specialist = book("制度通论", "适合想了解制度的人，不是面向初学者的中国通史。", null);
        var filter = RecommendationTopic.evidenceFor("想读中国古代通史");
        assertThat(filter.test(survey)).isTrue();
        assertThat(filter.test(specialist)).isFalse();
        assertThat(RecommendationTopic.evidenceFor("想读中国通史，不接受类似的书").test(specialist)).isFalse();
    }

    @Test
    void distinguishesProgrammingLanguagesAndUsesTableOfContents() {
        var java = book("Head First Java", null, "Java 基础；类和对象");
        var javascript = book("JavaScript 入门", null, "JavaScript 基础；函数");
        var filter = RecommendationTopic.evidenceFor("Java 入门");
        assertThat(filter.test(java)).isTrue();
        assertThat(filter.test(javascript)).isFalse();
    }

    @Test
    void recognizesNaturalBeginnerPhrasingAcrossLanguages() {
        var java = book("Head First Java", null, "Java 基础；类和对象");
        var effectiveJava = book("Effective Java", "适合已经熟悉 Java 语法的读者。", "类与接口；泛型与并发");
        var python = book("Python编程：从入门到实践", null, "Python 基础；函数与类");
        var c = book("C Primer Plus", null, "C 语言基础语法；循环与函数");
        var cReview = book("C程序设计语言", "适合学过一点 C 语言，想复习函数和指针的读者。", "类型与运算符；控制流；函数");
        var cSystem = book("深入理解计算机系统", "适合有 C 语言基础的读者。", "机器代码；虚拟内存");
        var effectiveC = book("Effective C", "面向已经学习过 C 语言语法的读者。", "C 类型与对象生命周期；整数与类型转换；动态内存分配");
        var cpp = book("C++ Primer", null, "C++ 基础语法；循环与函数");

        assertThat(RecommendationTopic.evidenceFor("初学 Java，有什么书推荐").test(java)).isTrue();
        assertThat(RecommendationTopic.evidenceFor("初学 Java，有什么书推荐").test(effectiveJava)).isFalse();
        var pythonIntro = RecommendationTopic.evidenceFor("没有学过 Python，想从变量、循环和函数开始");
        assertThat(pythonIntro.test(python)).isTrue();
        assertThat(pythonIntro.test(c)).isFalse();

        for (String query : new String[]{"我想学习 C 语言的基础知识", "我想学习 C 基础知识"}) {
            var filter = RecommendationTopic.evidenceFor(query);
            assertThat(filter.test(c)).isTrue();
            assertThat(filter.test(cReview)).isTrue();
            assertThat(filter.test(cSystem)).isFalse();
            assertThat(filter.test(effectiveC)).isFalse();
            assertThat(filter.test(cpp)).isFalse();
        }
        var cFromZero = RecommendationTopic.evidenceFor("零基础想学 C 语言");
        assertThat(cFromZero.test(c)).isTrue();
        assertThat(cFromZero.test(cReview)).isFalse();
        assertThat(cFromZero.test(python)).isFalse();
        assertThat(RecommendationTopic.evidenceFor("我有一点 C 语言基础，想学内存布局").test(cSystem)).isTrue();
    }

    @Test
    void distinguishesPriorKnowledgeFromTheRequestedDifficultyAcrossTopics() {
        var concurrency = book("并发实践", "适合已经写过 Java 程序的人。", "Java 线程池与锁");
        var javaBasics = book("Java核心技术 卷 I：基础知识", "适合学过一点编程、想从 Java 基础过渡的读者。", "基础语法");
        var photography = book("摄影构图进阶", "通过照片组讲故事。", null);
        assertThat(RecommendationTopic.evidenceFor("我已经掌握 Java 基础，想学线程池").test(concurrency)).isTrue();
        assertThat(RecommendationTopic.evidenceFor("想学 Java 基础").test(concurrency)).isFalse();
        assertThat(RecommendationTopic.wantsAdvanced("我想学习进阶的 Java 知识")).isTrue();
        assertThat(RecommendationTopic.wantsAdvanced("想学摄影构图进阶")).isTrue();
        assertThat(RecommendationTopic.wantsAdvanced("不想读摄影进阶，只想先入门")).isFalse();
        assertThat(RecommendationTopic.hasAdvancedEvidence(concurrency)).isTrue();
        assertThat(RecommendationTopic.hasAdvancedEvidence(photography)).isTrue();
        assertThat(RecommendationTopic.hasAdvancedEvidence(javaBasics)).isFalse();
        assertThat(RecommendationTopic.supplementalScope("我想学习进阶的 Java 知识").test(photography)).isFalse();
    }

    private static BookEmbeddings.IndexedBook book(String title, String summary, String toc) {
        return new BookEmbeddings.IndexedBook(1, 1, "馆藏", 1, title, "作者", null, 1, summary, toc, null);
    }
}
