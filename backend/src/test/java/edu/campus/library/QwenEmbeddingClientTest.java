package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class QwenEmbeddingClientTest {
    private static final String ENDPOINT =
            "https://maas.qianwenaiapi.com/api/v1/services/embeddings/text-embedding/text-embedding";
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final QwenEmbeddingClient client = new QwenEmbeddingClient(builder, "unit-test-key",
            "qwen3.7-text-embedding-flash", 2);

    @Test
    void sendsDocumentBatchAndReturnsVectorsInInputOrder() {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer unit-test-key"))
                .andExpect(content().json("""
                        {"model":"qwen3.7-text-embedding-flash","input":{"texts":["book A","book B"]},
                         "parameters":{"text_type":"document","dimension":2}}
                        """))
                .andRespond(withSuccess("""
                        {"request_id":"example","output":{"embeddings":[
                          {"index":1,"embedding":[0.2,0.4]},
                          {"text_index":0,"embedding":[0.1,0.3]}
                        ]},"usage":{"total_tokens":4}}
                        """, MediaType.APPLICATION_JSON));

        var vectors = client.embed(List.of("book A", "book B"), QwenEmbeddingClient.TextType.DOCUMENT);

        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).containsExactly(0.1f, 0.3f);
        assertThat(vectors.get(1)).containsExactly(0.2f, 0.4f);
        server.verify();
    }

    @Test
    void sendsQueryAndRejectsWrongDimension() {
        server.expect(requestTo(ENDPOINT)).andExpect(content().json("""
                {"parameters":{"text_type":"query","dimension":2}}
                """))
                .andRespond(withSuccess("""
                        {"output":{"embeddings":[{"text_index":0,"embedding":[0.1]}]}}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.embed(List.of("find a book"), QwenEmbeddingClient.TextType.QUERY))
                .isInstanceOf(QwenEmbeddingClient.Failure.class).hasMessageContaining("dimension");
        server.verify();
    }

    @Test
    void reportsHttpStatusWithoutExposingProviderBody() {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("provider error details"));

        assertThatThrownBy(() -> client.embed(List.of("find a book"), QwenEmbeddingClient.TextType.QUERY))
                .isInstanceOf(QwenEmbeddingClient.Failure.class).hasMessage("Qwen embedding returned HTTP 401.");
        server.verify();
    }
}
