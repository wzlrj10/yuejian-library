package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RecommendationTitleLookupTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            《边城》|边城
            请帮我找一下《Head First Java》。|Head First Java
            馆里有《边城》吗？|边城
            馆里是否有《建筑十书》|建筑十书
            我想借《边城》|边城
            《边城》可以借吗？|边城
            课程报告只允许读鲁思·本尼迪克特的《文化模式》，不接受《菊与刀》或者别的日本文化研究。|文化模式
            不要给相似书，只想借罗伯特·马丁的《代码整洁之道》，我们馆有吗？|代码整洁之道
            费孝通《江村经济》有吗？作业要核对这本书里的开弦弓村调查，其他乡村研究不能替代。|江村经济
            """)
    void recognizesClearSingleTitleRequests(String query, String title) {
        assertThat(RecommendationTitleLookup.requestedTitle(query)).isEqualTo(title);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "想找类似《边城》的书。",
            "我读过《边城》，想找其他乡村题材。",
            "不要推荐《边城》，我想读短篇小说。",
            "找《边城》或《呐喊》。",
            "馆里有《边城》吗？没有的话推荐类似的。",
            "找《边城》，不要《呐喊》，也可以推荐《城南旧事》。",
            "摄影入门"
    })
    void leavesOpenEndedAndAmbiguousRequestsToSemanticSearch(String query) {
        assertThat(RecommendationTitleLookup.requestedTitle(query)).isNull();
    }
}
