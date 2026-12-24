package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BookRecommendations {
    private static final Logger LOG = LoggerFactory.getLogger(BookRecommendations.class);
    static final int RESULT_LIMIT = 3;
    static final int CANDIDATE_LIMIT = 8;
    private static final int EXCERPT_LIMIT = 180;
    private static final int SOURCE_LIMIT = 800;
    private static final int REASON_LIMIT = 200;
    private static final Pattern PRIVATE_INPUT = Pattern.compile(
            "(?i)(?<![0-9])(?:1[3-9][0-9]{9}|[0-9]{17}[0-9X])(?![0-9])"
                    + "|(?:学号|身份证号|手机号)\\s*[:：]?\\s*[0-9]{5,}"
                    + "|(?:密码|password|api[ _-]?key)\\s*[:：=]\\s*\\S+"
                    + "|[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern LOAN_REQUEST = Pattern.compile(
            "^(?:(?:请帮我|请|帮我|我要|我想)\\s*)?"
                    + "(?:(?:办理)?(?:借书|还书|续借)|(?:查看|查询)(?:我的|本人)?借阅记录)"
                    + "(?:\\s*[《，。？！,.!?].*|\\s*)$");

    private final BookEmbeddings embeddings;
    private final Catalog catalog;
    private final ObjectProvider<QwenEmbeddingClient> provider;
    private final ObjectProvider<RecommendationGenerator> generators;
    private final ObjectProvider<RecommendationQueryPlanner> planners;
    private final RecommendationRateLimit rateLimit;
    private final double minSimilarity;
    private final boolean discoveryEnabled;

    BookRecommendations(BookEmbeddings embeddings, Catalog catalog, ObjectProvider<QwenEmbeddingClient> provider,
                        ObjectProvider<RecommendationGenerator> generators, ObjectProvider<RecommendationQueryPlanner> planners,
                        RecommendationRateLimit rateLimit,
                        @Value("${library.embedding.min-similarity}") double minSimilarity,
                        @Value("${library.recommendation.discovery-enabled}") boolean discoveryEnabled) {
        if (!Double.isFinite(minSimilarity) || minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("Embedding minimum similarity must be between 0 and 1.");
        }
        this.embeddings = embeddings;
        this.catalog = catalog;
        this.provider = provider;
        this.generators = generators;
        this.planners = planners;
        this.rateLimit = rateLimit;
        this.minSimilarity = minSimilarity;
        this.discoveryEnabled = discoveryEnabled;
    }

    @GetMapping("/api/recommendations/options")
    Options options() {
        return new Options(planners.getIfAvailable() != null);
    }

    @PostMapping("/api/recommendations")
    Result recommend(@Valid @RequestBody Input input, Principal principal) {
        return retrieve(input, principal, null, null, null).withMode(input.mode());
    }

    Result recommendDirection(Input input, Principal principal, String parent, String direction, Long representative) {
        return retrieve(input, principal, parent, direction, representative).withMode(input.mode());
    }

    private Result retrieve(Input input, Principal principal, String parent, String direction, Long representative) {
        String query = validatedQuery(input.query());
        long categoryId = input.categoryId() == null ? 0 : input.categoryId();
        if (categoryId != 0 && !catalog.categoryExists(categoryId)) {
            throw ApiFailure.invalid("Select an existing category.");
        }
        boolean availableOnly = Boolean.TRUE.equals(input.availableOnly());
        String title = RecommendationTitleLookup.requestedTitle(query);
        if (title != null) {
            var items = catalog.exactActiveTitles(title, categoryId, availableOnly, RESULT_LIMIT).stream()
                    .map(Item::fromCatalog).toList();
            return Result.of(MatchMode.EXACT_TITLE, items);
        }
        var mode = input.mode();
        boolean chatOnly = mode == Mode.CHAT_ONLY;
        if (discoveryEnabled || chatOnly) {
            // Exact equality against actual titles permits unquoted titles without turning a topic into a failed title lookup.
            var exact = catalog.exactActiveTitles(query, categoryId, availableOnly, RESULT_LIMIT);
            if (!exact.isEmpty() || (categoryId != 0 || availableOnly)
                    && !catalog.exactActiveTitles(query, 0, false, 1).isEmpty()) {
                return Result.of(MatchMode.EXACT_TITLE, exact.stream().map(Item::fromCatalog).toList());
            }
        }
        var intent = discoveryEnabled || chatOnly ? CatalogDiscovery.intent(parent == null ? query : parent) : null;
        if (intent != null && intent.clarify()) return Result.of(MatchMode.CLARIFY, List.of());

        var planner = mode == Mode.VECTOR_ONLY ? null : planners.getIfAvailable();
        boolean broadDiscovery = mode == Mode.CHAT_ASSISTED && planner != null
                && CatalogDiscovery.isBroadExplorationRequest(query);
        if (chatOnly) {
            if (planner == null) throw ChatCatalogRecommendations.unavailable();
            rateLimit.charge(principal.getName());
            return ChatCatalogRecommendations.select(catalog, planner, query, categoryId, availableOnly);
        }

        var client = provider.getIfAvailable();
        if (client == null) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_NOT_AVAILABLE", "Book recommendations are disabled.");
        }
        var profile = BookEmbeddings.IndexProfile.of(client);
        if (!embeddings.available(profile, categoryId, availableOnly)) {
            if ((categoryId == 0 && !availableOnly) || !embeddings.available(profile, 0, false)) {
                throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_INDEX_NOT_READY", "The book index is not ready.");
            }
            return Result.of(List.of());
        }

        rateLimit.charge(principal.getName());
        final var retrievalIntent = intent;
        // Apply explicit topic requirements before Top-K so a false positive cannot occupy a slot.
        var candidates = embeddings.candidates(profile, categoryId, availableOnly).stream()
                .filter(RecommendationTopic.evidenceFor(query))
                .filter(book -> retrievalIntent == null || CatalogDiscovery.permits(query, retrievalIntent, book))
                .toList();
        float[] queryVector;
        float[] topicVector = null;
        float[] parentVector = null;
        try {
            String topic = retrievalIntent == null ? null : retrievalIntent.topic();
            boolean useParent = direction != null && topic != null;
            var texts = new ArrayList<>(List.of(query));
            if (useParent) texts.add(parent);
            if (topic != null && !texts.contains(topic)) texts.add(topic);
            var vectors = client.embed(texts, QwenEmbeddingClient.TextType.QUERY);
            queryVector = vectors.get(0);
            if (useParent) parentVector = vectors.get(1);
            if (topic != null) topicVector = vectors.get(texts.indexOf(topic));
        } catch (QwenEmbeddingClient.Failure failure) {
            throw embeddingUnavailable(failure);
        }
        if (direction != null) {
            var scoped = parentVector == null ? candidates
                    : CatalogDiscovery.focusedScope(retrievalIntent, parentVector, topicVector, candidates, minSimilarity);
            if (representative != null && scoped.stream().noneMatch(book -> book.bookId() == representative)) {
                var withRepresentative = new ArrayList<>(scoped);
                candidates.stream().filter(book -> book.bookId() == representative).findFirst()
                        .ifPresent(withRepresentative::add);
                scoped = withRepresentative;
            }
            var matches = CatalogDiscovery.focusedMatches(direction, queryVector, scoped, representative);
            return Result.of(currentMatches(profile, categoryId, availableOnly, matches).stream()
                    .limit(RESULT_LIMIT).map(Item::retrieved).toList());
        }
        var matches = rank(queryVector, candidates, minSimilarity);
        if (broadDiscovery) {
            var expanded = RecommendationSupplement.discoveryCandidates(
                    query, matches, candidates, planner, client, minSimilarity);
            var catalogFallback = retrievalIntent != null && retrievalIntent.topic() != null
                    ? CatalogDiscovery.search(query, retrievalIntent, queryVector, topicVector, matches, candidates,
                            null, client, minSimilarity)
                    : List.<Match>of();
            var discovered = CatalogDiscovery.searchBroad(query, expanded, catalogFallback, planner);
            if (!discovered.isEmpty()) {
                var current = currentMatches(profile, categoryId, availableOnly, discovered);
                if (!current.isEmpty()) {
                    return Result.of(MatchMode.DISCOVERY,
                            current.stream().limit(RESULT_LIMIT).map(Item::retrieved).toList());
                }
            }
        }
        if (retrievalIntent != null) {
            matches = CatalogDiscovery.search(query, retrievalIntent, queryVector, topicVector, matches, candidates,
                    broadDiscovery ? null : planner, client, minSimilarity);
            matches = currentMatches(profile, categoryId, availableOnly, matches);
        } else if (!broadDiscovery && planner != null && (matches.isEmpty() || RecommendationTopic.wantsAdvanced(query))) {
            var scoped = candidates.stream().filter(RecommendationTopic.supplementalScope(query)).toList();
            var refined = RecommendationSupplement.refine(query, queryVector, matches, scoped, planner, client, minSimilarity);
            if (refined != matches) {
                matches = currentMatches(profile, categoryId, availableOnly, refined);
            }
        }
        matches = CatalogDiscovery.requireConcreteEvidence(query, matches);
        if (matches.stream().anyMatch(match -> match.direction() != null)) {
            return Result.of(MatchMode.DISCOVERY, matches.stream().limit(RESULT_LIMIT).map(Item::retrieved).toList());
        }
        var generator = mode == Mode.VECTOR_ONLY ? null : generators.getIfAvailable();
        if (matches.isEmpty() || generator == null) {
            return Result.of(matches.stream().limit(RESULT_LIMIT).map(Item::retrieved).toList());
        }
        return generated(query, generator, profile, categoryId, availableOnly, matches);
    }

    private static ApiFailure embeddingUnavailable(QwenEmbeddingClient.Failure failure) {
        LOG.warn("Recommendation query embedding failed: {}", failure.getMessage());
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_MODEL_UNAVAILABLE", "Text embedding is temporarily unavailable.");
    }

    private List<Match> currentMatches(BookEmbeddings.IndexProfile profile, long categoryId, boolean availableOnly, List<Match> matches) {
        if (matches.isEmpty()) return matches;
        var current = embeddings.currentBooks(profile, categoryId, availableOnly,
                        matches.stream().map(match -> match.book().bookId()).toList()).stream()
                .collect(Collectors.toMap(BookEmbeddings.IndexedBook::bookId, Function.identity()));
        return matches.stream().map(match -> {
            var book = current.get(match.book().bookId());
            return book != null && book.sameRevision(match.book())
                    ? new Match(book, match.score(), match.direction(), match.field(), match.evidence()) : null;
        }).filter(Objects::nonNull).toList();
    }

    static String validatedQuery(String input) {
        String query = input.strip();
        String isbn = query.replaceFirst("(?i)^ISBN(?:-1[03])?[\\s:：]*", "").replaceAll("[\\s-]", "");
        if (isbn.matches("[0-9]{9}[0-9Xx]|[0-9]{13}")) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "RAG_USE_ISBN_SEARCH", "Use the catalog ISBN search for a specific ISBN.");
        }
        if (PRIVATE_INPUT.matcher(query).find()) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "RAG_PRIVATE_INPUT", "Remove personal identifiers or credentials.");
        }
        if (LOAN_REQUEST.matcher(query).matches()) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "RAG_USE_LOANS", "Use the library desk or the loans page.");
        }
        return query;
    }

    static List<Match> rank(float[] query, List<BookEmbeddings.IndexedBook> books, double threshold) {
        double queryNormSquared = squaredNorm(query);
        if (queryNormSquared == 0) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_MODEL_UNAVAILABLE", "Text embedding returned a zero vector.");
        }
        return books.stream()
                .map(book -> new Match(book, similarity(query, queryNormSquared, book.embedding())))
                .filter(match -> match.score() >= threshold)
                .sorted(Comparator.comparingDouble(Match::score).reversed().thenComparingLong(match -> match.book().bookId()))
                .limit(CANDIDATE_LIMIT)
                .toList();
    }

    private Result generated(String query, RecommendationGenerator generator, BookEmbeddings.IndexProfile profile,
                             long categoryId, boolean availableOnly, List<Match> matches) {
        var candidates = matches.stream().map(Match::candidate).toList();
        List<RecommendationGenerator.Suggestion> suggestions;
        try {
            suggestions = generator.generate(query, candidates);
        } catch (RecommendationGenerator.Failure failure) {
            LOG.warn("Recommendation generation failed.");
            throw generationUnavailable();
        }
        if (suggestions == null || suggestions.size() > RESULT_LIMIT) throw generationUnavailable();
        if (suggestions.isEmpty()) return Result.of(List.of());

        var candidateById = candidates.stream().collect(Collectors.toMap(
                RecommendationGenerator.Candidate::bookId, Function.identity()));
        var matchesById = matches.stream().collect(Collectors.toMap(match -> match.book().bookId(), Function.identity()));
        var acceptedIds = new HashSet<Long>();
        var accepted = new ArrayList<RecommendationGenerator.Suggestion>();
        for (var suggestion : suggestions) {
            if (suggestion == null || !valid(suggestion, candidateById.get(suggestion.bookId()))) continue;
            if (acceptedIds.add(suggestion.bookId())) accepted.add(suggestion);
        }
        if (accepted.isEmpty()) throw generationUnavailable();

        var current = embeddings.currentBooks(profile, categoryId, availableOnly, List.copyOf(acceptedIds)).stream()
                .collect(Collectors.toMap(BookEmbeddings.IndexedBook::bookId, Function.identity()));
        var items = new ArrayList<Item>();
        for (var suggestion : accepted) {
            var match = matchesById.get(suggestion.bookId());
            var book = current.get(suggestion.bookId());
            if (book == null || !book.sameRevision(match.book())) continue;
            String field = suggestion.evidenceField() == EvidenceField.SUMMARY ? book.summary() : book.tocSummary();
            if (field == null || !field.contains(suggestion.evidenceExcerpt())) continue;
            items.add(Item.create(book, match.score(), suggestion.reason().strip(), suggestion.evidenceField(),
                    suggestion.evidenceExcerpt()));
        }
        return Result.of(items);
    }

    private static boolean valid(RecommendationGenerator.Suggestion suggestion, RecommendationGenerator.Candidate candidate) {
        String reason = suggestion.reason();
        String evidence = suggestion.evidenceExcerpt();
        if (candidate == null || suggestion.evidenceField() == null
                || reason == null || reason.isBlank() || reason.length() > REASON_LIMIT
                || evidence == null || evidence.isBlank() || evidence.length() > EXCERPT_LIMIT
                || PRIVATE_INPUT.matcher(reason).find()) {
            return false;
        }
        String source = suggestion.evidenceField() == EvidenceField.SUMMARY ? candidate.summary() : candidate.tocSummary();
        return source != null && source.contains(evidence);
    }

    private static ApiFailure generationUnavailable() {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_GENERATION_UNAVAILABLE",
                "Recommendation generation is temporarily unavailable.");
    }

    static String excerpt(String text, int limit) {
        if (text == null || text.isBlank()) return null;
        String source = text.strip();
        int count = Math.min(limit, source.codePointCount(0, source.length()));
        return source.substring(0, source.offsetByCodePoints(0, count));
    }

    private static double squaredNorm(float[] values) {
        double sum = 0;
        for (float value : values) sum += (double) value * value;
        return sum;
    }

    private static double similarity(float[] query, double queryNormSquared, byte[] bytes) {
        var vector = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        double dot = 0;
        double normSquared = 0;
        for (float term : query) {
            double value = vector.get();
            if (!Double.isFinite(value)) return Double.NEGATIVE_INFINITY;
            dot += term * value;
            normSquared += value * value;
        }
        if (normSquared == 0) return Double.NEGATIVE_INFINITY;
        return Math.max(-1, Math.min(1, dot / Math.sqrt(queryNormSquared * normSquared)));
    }

    static double similarity(float[] query, BookEmbeddings.IndexedBook book) {
        return similarity(query, squaredNorm(query), book.embedding());
    }

    record Input(@NotBlank @Size(max = 300) String query, @Positive Long categoryId, Boolean availableOnly, Mode mode) {}
    record Options(boolean chatAvailable) {}

    enum Status { MATCHES, NO_MATCH }
    enum EvidenceField { SUMMARY, TOC_SUMMARY }

    enum Mode { VECTOR_ONLY, CHAT_ASSISTED, CHAT_ONLY }
    enum MatchMode { EXACT_TITLE, SEMANTIC, DISCOVERY, CLARIFY, CHAT_ONLY }

    record Result(Status status, List<Item> items, MatchMode matchMode, Mode mode) {
        static Result of(List<Item> items) {
            return of(MatchMode.SEMANTIC, items);
        }

        static Result of(MatchMode mode, List<Item> items) {
            return new Result(items.isEmpty() ? Status.NO_MATCH : Status.MATCHES, items, mode, null);
        }

        Result withMode(Mode requested) {
            return new Result(status, items, matchMode, requested);
        }
    }

    record Match(BookEmbeddings.IndexedBook book, double score, String direction, EvidenceField field, String evidence) {
        Match(BookEmbeddings.IndexedBook book, double score) {
            this(book, score, null, null, null);
        }

        RecommendationGenerator.Candidate candidate() {
            return new RecommendationGenerator.Candidate(book.bookId(), book.title(), book.author(),
                    excerpt(book.summary(), SOURCE_LIMIT), excerpt(book.tocSummary(), SOURCE_LIMIT));
        }
    }

    record Item(long bookId, long categoryId, String title, String author, String coverPath, int stockAvailable,
                Double score, String reason, EvidenceField evidenceField, String evidenceExcerpt, String direction) {
        static Item fromCatalog(Book book) {
            String summary = excerpt(book.summary(), EXCERPT_LIMIT);
            return new Item(book.id(), book.categoryId(), book.title(), book.author(), book.coverPath(),
                    book.stockAvailable(), null, null, summary == null ? EvidenceField.TOC_SUMMARY : EvidenceField.SUMMARY,
                    summary == null ? excerpt(book.tocSummary(), EXCERPT_LIMIT) : summary, null);
        }

        static Item retrieved(Match match) {
            var book = match.book();
            String summary = excerpt(book.summary(), EXCERPT_LIMIT);
            return new Item(book.bookId(), book.categoryId(), book.title(), book.author(), book.coverPath(),
                    book.stockAvailable(), Double.isFinite(match.score()) ? match.score() : null, null,
                    match.field() != null ? match.field() : summary == null ? EvidenceField.TOC_SUMMARY : EvidenceField.SUMMARY,
                    match.evidence() != null ? excerpt(match.evidence(), EXCERPT_LIMIT)
                            : summary == null ? excerpt(book.tocSummary(), EXCERPT_LIMIT) : summary, match.direction());
        }

        static Item create(BookEmbeddings.IndexedBook book, double score, String reason, EvidenceField field, String evidence) {
            return new Item(book.bookId(), book.categoryId(), book.title(), book.author(), book.coverPath(),
                    book.stockAvailable(), score, reason, field, evidence, null);
        }
    }
}
