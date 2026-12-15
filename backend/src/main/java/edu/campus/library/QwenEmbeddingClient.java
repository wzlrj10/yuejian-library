package edu.campus.library;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "library.embedding", name = "enabled", havingValue = "true")
class QwenEmbeddingConfiguration {
    @Bean
    QwenEmbeddingClient qwenEmbeddingClient(RestClient.Builder builder,
                                           @Value("${library.embedding.api-key}") String apiKey,
                                           @Value("${library.embedding.model}") String model,
                                           @Value("${library.embedding.dimensions}") int dimensions) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return new QwenEmbeddingClient(builder.requestFactory(factory), apiKey, model, dimensions);
    }
}

class QwenEmbeddingClient {
    private static final URI ENDPOINT = URI.create(
            "https://maas.qianwenaiapi.com/api/v1/services/embeddings/text-embedding/text-embedding");
    static final int BATCH_LIMIT = 10;

    private final RestClient client;
    private final String model;
    private final int dimensions;

    QwenEmbeddingClient(RestClient.Builder builder, String apiKey, String model, int dimensions) {
        if (apiKey.isBlank() || apiKey.strip().startsWith("sk-sp-")) {
            throw new IllegalArgumentException("DASHSCOPE_API_KEY must be a Qwen AI pay-as-you-go API key.");
        }
        if (model.isBlank() || model.strip().length() > 120 || dimensions < 1 || dimensions > 4096) {
            throw new IllegalArgumentException("Use a model name of 1 to 120 characters and 1 to 4096 dimensions.");
        }
        this.client = builder.defaultHeaders(headers -> headers.setBearerAuth(apiKey.strip())).build();
        this.model = model.strip();
        this.dimensions = dimensions;
    }

    String model() {
        return model;
    }

    int dimensions() {
        return dimensions;
    }

    List<float[]> embed(List<String> texts, TextType textType) {
        if (texts.isEmpty() || texts.size() > BATCH_LIMIT || texts.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Provide between 1 and " + BATCH_LIMIT + " non-blank texts.");
        }
        var request = new Request(model, new Input(texts),
                new Parameters(textType.name().toLowerCase(Locale.ROOT), dimensions));
        Response response;
        try {
            response = client.post().uri(ENDPOINT).contentType(MediaType.APPLICATION_JSON)
                    .body(request).retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (req, res) -> {
                        throw new Failure("Qwen embedding returned HTTP " + res.getStatusCode().value() + ".");
                    })
                    .body(Response.class);
        } catch (RestClientException e) {
            throw new Failure("Qwen embedding request failed or the response could not be decoded.");
        }
        return orderedVectors(response, texts.size());
    }

    private List<float[]> orderedVectors(Response response, int count) {
        if (response == null || (response.code() != null && !response.code().isEmpty())
                || response.output() == null || response.output().embeddings() == null
                || response.output().embeddings().size() != count) {
            throw new Failure("Qwen embedding returned an unexpected number of vectors or a provider error.");
        }
        var vectors = new float[count][];
        for (Vector vector : response.output().embeddings()) {
            if (vector == null || vector.index() == null || vector.index() < 0 || vector.index() >= count
                    || vectors[vector.index()] != null || vector.embedding() == null
                    || vector.embedding().length != dimensions) {
                throw new Failure("Qwen embedding returned an invalid vector index or dimension.");
            }
            for (float value : vector.embedding()) {
                if (!Float.isFinite(value)) {
                    throw new Failure("Qwen embedding returned a non-finite vector value.");
                }
            }
            vectors[vector.index()] = vector.embedding();
        }
        return List.of(vectors);
    }

    enum TextType { DOCUMENT, QUERY }

    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }

    private record Request(String model, Input input, Parameters parameters) {}
    private record Input(List<String> texts) {}
    private record Parameters(@JsonProperty("text_type") String textType, int dimension) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Response(String code, Output output) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Output(List<Vector> embeddings) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Vector(@JsonAlias("text_index") Integer index, float[] embedding) {}
}
