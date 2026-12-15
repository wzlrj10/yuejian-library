package edu.campus.library;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("mysql")
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "library.embedding.evaluate", havingValue = "true")
class RetrievalEvaluation implements ApplicationRunner {
    private static final double WEAK_RESULT_CEILING = 0.52;
    private static final double MIN_LEAD_TO_TRIM = 0.18;
    private final BookEmbeddings index;
    private final Catalog catalog;
    private final QwenEmbeddingClient client;
    private final ObjectMapper json;
    private final Path input;
    private final Path output;
    private final double currentThreshold;
    private final Path revisionInput;

    RetrievalEvaluation(BookEmbeddings index, Catalog catalog, QwenEmbeddingClient client, ObjectMapper json,
                        @Value("${library.embedding.evaluation-input:scripts/rag/fixtures/rag-evaluation-v1.json}") String input,
                        @Value("${library.embedding.evaluation-output:backend/target/rag-evaluation-v1.json}") String output,
                        @Value("${library.embedding.min-similarity}") double currentThreshold,
                        @Value("${library.embedding.evaluation-revision:}") String revisionInput) {
        this.index = index;
        this.catalog = catalog;
        this.client = client;
        this.json = json;
        this.input = Path.of(input);
        this.output = Path.of(output);
        this.currentThreshold = currentThreshold;
        this.revisionInput = revisionInput.isBlank() ? null : Path.of(revisionInput);
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!Double.isFinite(currentThreshold) || currentThreshold < 0 || currentThreshold > 1) {
            throw new IllegalArgumentException("Invalid configured similarity threshold.");
        }
        if (samePath(input, output) || revisionInput != null && samePath(revisionInput, output)) {
            throw new IllegalArgumentException("Evaluation output must not overwrite an input file.");
        }
        List<Question> questions;
        try (var in = Files.newInputStream(input)) {
            questions = json.readValue(in, new TypeReference<>() {});
        }
        if (questions == null || questions.isEmpty()) {
            throw new IllegalArgumentException("Evaluation question set is empty.");
        }
        var profile = BookEmbeddings.IndexProfile.of(client);
        var allBooks = index.candidates(profile, 0, false);
        if (allBooks.isEmpty()) throw new IllegalStateException("No current book embeddings found.");
        var categories = catalog.categories().stream().collect(Collectors.toMap(Category::name, Category::id));
        var prepared = new ArrayList<Prepared>();
        var ids = new HashSet<String>();
        for (Question q : questions) {
            if (q == null || q.id() == null || q.id().isBlank() || !ids.add(q.id()) || q.split() == null
                    || q.query() == null || q.query().isBlank() || q.query().length() > 300
                    || q.expectedError() != null && !q.titles().isEmpty()) {
                throw new IllegalArgumentException("Invalid evaluation question.");
            }
            Long category = q.category() == null ? Long.valueOf(0) : categories.get(q.category());
            if (category == null) throw new IllegalArgumentException("Unknown category for " + q.id());
            boolean availableOnly = Boolean.TRUE.equals(q.availableOnly());
            var pool = category == 0 && !availableOnly ? allBooks : index.candidates(profile, category, availableOnly);
            if (!q.titles().isEmpty()) {
                for (String title : q.titles()) {
                    if (allBooks.stream().filter(book -> book.title().equals(title)).count() != 1) {
                        throw new IllegalStateException("Expected title missing or ambiguous for " + q.id() + ": " + title);
                    }
                }
                if (pool.stream().noneMatch(book -> q.titles().contains(book.title()))) {
                    throw new IllegalStateException("No expected title satisfies the current filters for " + q.id());
                }
            }
            boolean constraintsPass = pool.stream().allMatch(book -> (category == 0 || book.categoryId() == category)
                    && (!availableOnly || book.stockAvailable() > 0));
            prepared.add(new Prepared(q, pool, constraintsPass));
        }
        var revision = revisionInput == null ? null : json.readValue(revisionInput.toFile(), Revision.class);
        var revisedBook = revision == null ? null : previewRevision(revision, allBooks);
        var results = new ArrayList<Trial>();
        for (var trial : prepared) results.add(evaluate(trial, revisedBook));
        var policies = new LinkedHashSet<Policy>();
        for (double threshold : List.of(0.40, 0.42, currentThreshold, 0.45, 0.47, 0.50).stream().sorted().toList()) {
            policies.add(new Policy(threshold, false, false));
        }
        policies.add(new Policy(currentThreshold, true, false));
        policies.add(new Policy(0.42, true, false));
        if (revisedBook != null) {
            policies.add(new Policy(currentThreshold, false, true));
            policies.add(new Policy(0.42, false, true));
        }
        var scores = new ArrayList<Metrics>();
        for (Split split : Split.values()) {
            var group = results.stream().filter(t -> t.split() == split).toList();
            if (group.isEmpty() && split == Split.DIAGNOSTIC) continue;
            if (group.isEmpty()) throw new IllegalArgumentException("No questions for " + split);
            for (Policy policy : policies) scores.add(Metrics.of(split, group, policy));
        }
        json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),
                new Report(profile.model(), profile.dimensions(), profile.key(), allBooks.size(), currentThreshold,
                        BookRecommendations.CANDIDATE_LIMIT, BookRecommendations.RESULT_LIMIT,
                        WEAK_RESULT_CEILING, MIN_LEAD_TO_TRIM, revision, scores, results));
    }

    private static boolean samePath(Path input, Path output) throws IOException {
        return input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())
                || Files.exists(output) && Files.isSameFile(input, output);
    }

    private BookEmbeddings.IndexedBook previewRevision(Revision revision, List<BookEmbeddings.IndexedBook> allBooks) {
        var matchingBooks = allBooks.stream().filter(book -> book.title().equals(revision.title())).toList();
        if (matchingBooks.size() != 1 || revision.summary() == null || revision.summary().isBlank()) {
            throw new IllegalArgumentException("The evaluation revision must identify one indexed title and provide a summary.");
        }
        var book = matchingBooks.get(0);
        if (revision.summary().equals(book.summary())) {
            throw new IllegalArgumentException("The evaluation summary must differ from the current catalog.");
        }
        var source = BookEmbeddings.sourceText(book.title(), book.author(), book.categoryName(),
                revision.summary(), book.tocSummary());
        var vector = client.embed(List.of(source), QwenEmbeddingClient.TextType.DOCUMENT).get(0);
        return new BookEmbeddings.IndexedBook(book.bookId(), book.categoryId(), book.categoryName(),
                book.contentVersion(), book.title(), book.author(), book.coverPath(), book.stockAvailable(),
                revision.summary(), book.tocSummary(), BookEmbeddings.encode(vector));
    }

    private Trial evaluate(Prepared prepared, BookEmbeddings.IndexedBook revisedBook) {
        var q = prepared.question();
        var matches = List.<Candidate>of();
        String guardCode = null;
        String query = null;
        try {
            query = BookRecommendations.validatedQuery(q.query());
        } catch (ApiFailure guard) {
            guardCode = guard.code;
        }
        Long embeddingMillis = null;
        List<Candidate> revisedMatches = null;
        Double originalBookScore = null;
        Double revisedBookScore = null;
        // Never submit policy-probe inputs to the provider, even if a guard regresses.
        if (guardCode == null && q.expectedError() == null && !prepared.books().isEmpty()) {
            long start = System.nanoTime();
            var vector = client.embed(List.of(query), QwenEmbeddingClient.TextType.QUERY).get(0);
            embeddingMillis = (System.nanoTime() - start) / 1_000_000;
            matches = candidates(vector, prepared.books());
            if (revisedBook != null) {
                var original = prepared.books().stream().filter(book -> book.bookId() == revisedBook.bookId()).findFirst();
                if (original.isPresent()) {
                    originalBookScore = bookScore(vector, original.get());
                    revisedBookScore = bookScore(vector, revisedBook);
                    revisedMatches = candidates(vector, prepared.books().stream()
                            .map(book -> book.bookId() == revisedBook.bookId() ? revisedBook : book).toList());
                }
            }
        }
        return new Trial(q.id(), q.split(), q.category() != null || Boolean.TRUE.equals(q.availableOnly()),
                prepared.constraintsPass(), q.titles(), q.expectedError(), guardCode, embeddingMillis,
                matches, revisedMatches, originalBookScore, revisedBookScore);
    }

    private static List<Candidate> candidates(float[] vector, List<BookEmbeddings.IndexedBook> books) {
        return BookRecommendations.rank(vector, books, -1).stream()
                .map(match -> new Candidate(match.book().bookId(), match.book().title(), match.score())).toList();
    }

    private static Double bookScore(float[] vector, BookEmbeddings.IndexedBook book) {
        return candidates(vector, List.of(book)).stream().findFirst().map(Candidate::score).orElse(null);
    }

    enum Split { TUNING, HOLDOUT, DIAGNOSTIC }

    record Revision(String title, String summary) {}

    record Question(String id, Split split, String query, String category, Boolean availableOnly,
                    List<String> expectedTitles, String expectedError) {
        List<String> titles() { return expectedTitles == null ? List.of() : expectedTitles; }
    }

    private record Prepared(Question question, List<BookEmbeddings.IndexedBook> books, boolean constraintsPass) {}
    record Candidate(long bookId, String title, double score) {}

    record Policy(double threshold, boolean trimWeakResults, boolean revised) {
        List<Candidate> results(List<Candidate> ranked) {
            if (ranked.isEmpty()) return List.of();
            double leader = ranked.get(0).score();
            return ranked.stream().filter(c -> c.score() >= threshold)
                    .filter(c -> !trimWeakResults || c.score() >= WEAK_RESULT_CEILING
                            || leader - c.score() < MIN_LEAD_TO_TRIM)
                    .limit(BookRecommendations.RESULT_LIMIT).toList();
        }
    }

    private record Trial(String id, Split split, boolean filtered, boolean constraintsPass, List<String> expectedTitles,
                         String expectedError, String actualError, Long embeddingMillis, List<Candidate> rawTopK,
                         List<Candidate> revisedTopK, Double originalBookScore, Double revisedBookScore) {
        List<Candidate> ranked(Policy policy) {
            return policy.revised() && revisedTopK != null ? revisedTopK : rawTopK;
        }

        boolean hit(List<Candidate> candidates) {
            return candidates.stream().anyMatch(c -> expectedTitles.contains(c.title()));
        }
    }

    private record Metrics(Split split, double threshold, boolean trimWeakResults, boolean revised,
                           int positives, long hitAt1, long hitAt3, long hitAt8,
                           int negatives, long correctNoMatch, int guards, long correctGuards,
                           long filtered, long correctFilters, long returnedOnPositives, long unlistedOnPositives) {
        static Metrics of(Split split, List<Trial> group, Policy policy) {
            var positives = group.stream().filter(t -> !t.expectedTitles().isEmpty()).toList();
            var negatives = group.stream().filter(t -> t.expectedTitles().isEmpty() && t.expectedError() == null).toList();
            var guards = group.stream().filter(t -> t.expectedError() != null).toList();
            return new Metrics(split, policy.threshold(), policy.trimWeakResults(), policy.revised(), positives.size(),
                    positives.stream().filter(t -> t.hit(policy.results(t.ranked(policy)).stream().limit(1).toList())).count(),
                    positives.stream().filter(t -> t.hit(policy.results(t.ranked(policy)))).count(),
                    positives.stream().filter(t -> t.hit(t.ranked(policy).stream()
                            .filter(c -> c.score() >= policy.threshold()).toList())).count(),
                    negatives.size(), negatives.stream().filter(t -> t.actualError() == null
                            && policy.results(t.ranked(policy)).isEmpty()).count(),
                    guards.size(), guards.stream().filter(t -> t.expectedError().equals(t.actualError())).count(),
                    group.stream().filter(Trial::filtered).count(),
                    group.stream().filter(Trial::filtered).filter(Trial::constraintsPass).count(),
                    positives.stream().mapToLong(t -> policy.results(t.ranked(policy)).size()).sum(),
                    positives.stream().mapToLong(t -> policy.results(t.ranked(policy)).stream()
                            .filter(c -> !t.expectedTitles().contains(c.title())).count()).sum());
        }
    }

    private record Report(String model, int dimensions, String indexKey, int indexedBooks, double configuredThreshold,
                          int topK, int topN, double weakResultCeiling, double minLeadToTrim, Revision revision,
                          List<Metrics> metrics, List<Trial> trials) {}
}
