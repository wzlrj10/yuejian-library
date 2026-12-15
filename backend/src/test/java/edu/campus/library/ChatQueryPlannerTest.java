package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import tools.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ChatQueryPlannerTest {
    private static final String URL = "https://chat.example.test/v1/chat/completions";
    private final ObjectMapper json = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final ChatQueryPlanner planner = new ChatQueryPlanner(builder, json, URL, "test-key", "school-test-model");

    @Test
    void sendsOnlyTheReadingRequestAndReadsACompatibleChatReply() throws Exception {
        String query = "我想学习进阶的 Java 知识";
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.model").value("school-test-model"))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.max_tokens").value(512))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content").value(query))
                .andRespond(withSuccess(reply("```json\n{\"queries\":[\"Java 并发线程池\",\"Java 泛型设计\"]}\n```", "stop"),
                        MediaType.APPLICATION_JSON));
        assertThat(planner.expand(query)).containsExactly("Java 并发线程池", "Java 泛型设计");
        server.verify();
    }

    @Test
    void selectsOnlyStructuredCatalogIds() throws Exception {
        var choices = List.of(new RecommendationQueryPlanner.CatalogChoice(13, "摄影构图", null, "取景"));
        server.expect(requestTo(URL)).andExpect(jsonPath("$.messages[1].content")
                        .value("{\"query\":\"想学构图\",\"candidates\":[{\"id\":13,\"title\":\"摄影构图\",\"summary\":null,\"toc\":\"取景\"}]}"))
                .andExpect(jsonPath("$.thinking").doesNotExist())
                .andRespond(withSuccess(reply("{\"ids\":[13]}", "stop"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(reply("{\"ids\":[\"13\"]}", "stop"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andExpect(jsonPath("$.thinking.type").value("disabled"))
                .andRespond(withSuccess(reply("{\"ids\":[13]}", "stop"), MediaType.APPLICATION_JSON));
        assertThat(planner.selectBooks("想学构图", choices)).containsExactly(13L);
        assertThatThrownBy(() -> planner.selectBooks("想学构图", choices))
                .isInstanceOf(RecommendationQueryPlanner.Failure.class);
        assertThat(new ChatQueryPlanner(builder, json, URL, "test-key", "deepseek-test").selectBooks("想学构图", choices))
                .containsExactly(13L);
        server.verify();
    }

    @Test
    void rejectsIncompleteStructuredResponsesAndProviderErrorsWithoutExposingTheBody() throws Exception {
        server.expect(requestTo(URL)).andRespond(withSuccess(reply("{\"queries\":[\"Java 并发\"]}", "length"),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(reply("{\"queries\":[123]}", "stop"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(reply("{\"queries\":[]} extra", "stop"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("provider diagnostic secret"));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> planner.expand("进阶书")).isInstanceOf(RecommendationQueryPlanner.Failure.class)
                    .hasMessageNotContaining("provider diagnostic secret");
        }
        server.verify();
    }

    @Test
    void acceptsAVersionedBaseAndKeepsAnExistingEndpoint() throws Exception {
        for (String base : List.of("https://chat.example.test/v1", "https://chat.example.test/v1/", URL + "/")) {
            server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess(reply("{\"queries\":[]}", "stop"), MediaType.APPLICATION_JSON));
        }
        for (String base : List.of("https://chat.example.test/v1", "https://chat.example.test/v1/", URL + "/")) {
            assertThat(new ChatQueryPlanner(builder, json, base, "test-key", "test-model").expand("进阶书")).isEmpty();
        }
        server.verify();
    }

    @Test
    void rejectsUnsupportedPathsAndCredentialsInTheUrl() {
        for (String bad : List.of("https://chat.example.test/unversioned", "http://chat.example.test/v1",
                "https://a:b@chat.example.test/v1/chat/completions", URL + "?key=ignored")) {
            assertThatThrownBy(() -> new ChatQueryPlanner(RestClient.builder(), json, bad, "test-key", "test-model"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(bad);
        }
    }

    @Test
    void omitsBearerCredentialsForAnUnauthenticatedLoopbackServerOnly() throws Exception {
        String base = "http://127.0.0.1:18081/v1";
        builder.defaultHeader("Authorization", "Bearer inherited-test-token");
        server.expect(requestTo(base + "/chat/completions"))
                .andExpect(request -> assertThat(request.getHeaders().containsHeader("Authorization")).isFalse())
                .andRespond(withSuccess(reply("{\"queries\":[]}", "stop"), MediaType.APPLICATION_JSON));

        assertThat(new ChatQueryPlanner(builder, json, base, "", "qwen3.5-4b").expand("找书")).isEmpty();
        assertThatThrownBy(() -> new ChatQueryPlanner(RestClient.builder(), json, URL, "", "test-model"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LIBRARY_CHAT_API_KEY");
        server.verify();
    }

    @Test
    void contextRewriteOnlySendsTheLatestRequestAndACompactPreviousTopic() throws Exception {
        server.expect(requestTo(URL)).andExpect(jsonPath("$.max_tokens").value(256))
                .andExpect(jsonPath("$.messages[1].content").value(
                        "{\"previousQuery\":\"我想学 Java\",\"directions\":[\"并发\"],\"latestQuery\":\"重点想看线程池\"}"))
                .andRespond(withSuccess(reply("{\"query\":\"想学 Java 并发的线程池\"}", "stop"), MediaType.APPLICATION_JSON));
        assertThat(planner.followUp("重点想看线程池", "我想学 Java", List.of("并发")))
                .isEqualTo("想学 Java 并发的线程池");
        server.verify();
    }

    private String reply(String message, String finishReason) throws Exception {
        return json.writeValueAsString(java.util.Map.of("choices", List.of(java.util.Map.of(
                "finish_reason", finishReason, "message", java.util.Map.of("content", message)))));
    }
}
