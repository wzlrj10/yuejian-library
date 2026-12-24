package edu.campus.library;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RecommendationSupplement {
    static final int MAX_QUERIES = 3;
    private static final int MAX_TERM_LENGTH = 100;
    private static final double ORIGINAL_SCORE_MARGIN = 0.12;
    private static final Pattern NON_SEARCH_TERM = Pattern.compile("(?i)https?://|www\\.|[《》<>]|(?<![\\p{L}\\p{N}])ISBN|"
            + "[\\p{Cntrl}\\p{Cf}]");
    private static final Logger LOG = LoggerFactory.getLogger(RecommendationSupplement.class);

    private RecommendationSupplement() {}

    static List<BookRecommendations.Match> discoveryCandidates(String query,
            List<BookRecommendations.Match> baseline, List<BookEmbeddings.IndexedBook> scoped,
            RecommendationQueryPlanner planner, QwenEmbeddingClient client, double threshold) {
        if (scoped.isEmpty()) return baseline;

        long started = System.nanoTime();
        try {
            var terms = usableTerms(query, planner.expand(query));
            if (terms.isEmpty()) return baseline;
            var vectors = client.embed(terms, QwenEmbeddingClient.TextType.QUERY);
            var lists = new ArrayList<List<BookRecommendations.Match>>(vectors.size());
            for (float[] vector : vectors) lists.add(BookRecommendations.rank(vector, scoped, threshold));

            var candidates = new LinkedHashMap<Long, BookRecommendations.Match>();
            baseline.forEach(match -> candidates.putIfAbsent(match.book().bookId(), match));
            for (int rank = 0; rank < BookRecommendations.CANDIDATE_LIMIT && candidates.size() < 20; rank++) {
                for (var list : lists) {
                    if (rank >= list.size()) continue;
                    var match = list.get(rank);
                    candidates.putIfAbsent(match.book().bookId(), match);
                    if (candidates.size() == 20) break;
                }
            }
            LOG.debug("Recommendation discovery candidates: terms={}, candidates={}, elapsedMs={}",
                    terms.size(), candidates.size(), (System.nanoTime() - started) / 1_000_000);
            return List.copyOf(candidates.values());
        } catch (RecommendationQueryPlanner.Failure | QwenEmbeddingClient.Failure failure) {
            LOG.warn("Recommendation discovery expansion unavailable; using first-pass results.");
            return baseline;
        } catch (ApiFailure failure) {
            if (!"RAG_MODEL_UNAVAILABLE".equals(failure.code)) throw failure;
            LOG.warn("Recommendation discovery embedding unusable; using first-pass results.");
            return baseline;
        }
    }

    static List<BookRecommendations.Match> refine(String query, float[] originalVector, List<BookRecommendations.Match> baseline,
            List<BookEmbeddings.IndexedBook> scoped, RecommendationQueryPlanner planner,
            QwenEmbeddingClient client, double threshold) {
        if (scoped.isEmpty()) return baseline;
        if (RecommendationTopic.wantsAdvanced(query)) {
            scoped = scoped.stream().filter(RecommendationTopic::hasAdvancedEvidence).toList();
            var ids = scoped.stream().map(BookEmbeddings.IndexedBook::bookId).collect(Collectors.toSet());
            var primary = baseline.stream().filter(match -> ids.contains(match.book().bookId())).toList();
            if (!primary.isEmpty()) return primary;
        } else if (!baseline.isEmpty()) {
            return baseline;
        }
        // A rewrite cannot admit a book with almost no relation to the original query.
        double floor = Math.max(0, threshold - ORIGINAL_SCORE_MARGIN);
        scoped = scoped.stream().filter(book -> BookRecommendations.similarity(originalVector, book) >= floor).toList();
        if (scoped.isEmpty()) return baseline;

        long started = System.nanoTime();
        try {
            var terms = usableTerms(query, planner.expand(query));
            if (terms.isEmpty()) return baseline;
            var vectors = client.embed(terms, QwenEmbeddingClient.TextType.QUERY);
            var lists = new ArrayList<List<BookRecommendations.Match>>(terms.size());
            for (float[] vector : vectors) lists.add(BookRecommendations.rank(vector, scoped, threshold));
            var supplemented = interleave(lists);
            LOG.debug("Recommendation supplemental search: terms={}, candidates={}, elapsedMs={}",
                    terms.size(), supplemented.size(), (System.nanoTime() - started) / 1_000_000);
            return supplemented.isEmpty() ? baseline : supplemented;
        } catch (RecommendationQueryPlanner.Failure | QwenEmbeddingClient.Failure failure) {
            // Optional provider failures should not turn a valid baseline into an error.
            LOG.warn("Recommendation supplemental search unavailable; using first-pass results.");
            return baseline;
        } catch (ApiFailure failure) {
            if (!"RAG_MODEL_UNAVAILABLE".equals(failure.code)) throw failure;
            LOG.warn("Recommendation supplemental embedding unusable; using first-pass results.");
            return baseline;
        }
    }

    private static List<String> usableTerms(String original, List<String> proposed) {
        if (proposed == null || proposed.size() > MAX_QUERIES) return List.of();
        var seen = new HashSet<String>();
        seen.add(normalize(original));
        var terms = new ArrayList<String>(MAX_QUERIES);
        for (String value : proposed) {
            if (value == null) continue;
            String term = Normalizer.normalize(value.strip(), Normalizer.Form.NFKC);
            if (term.isBlank() || term.length() > MAX_TERM_LENGTH || NON_SEARCH_TERM.matcher(term).find()
                    || !seen.add(normalize(term))) continue;
            try {
                terms.add(BookRecommendations.validatedQuery(term));
            } catch (ApiFailure invalid) {
                // Never send a generated URL, private input, or non-search request for embedding.
            }
        }
        return List.copyOf(terms);
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{P}]+", "");
    }

    private static List<BookRecommendations.Match> interleave(List<List<BookRecommendations.Match>> lists) {
        var result = new ArrayList<BookRecommendations.Match>();
        var seen = new HashSet<Long>();
        for (int rank = 0; rank < BookRecommendations.CANDIDATE_LIMIT; rank++) {
            for (var list : lists) {
                if (rank >= list.size()) continue;
                var match = list.get(rank);
                if (seen.add(match.book().bookId())) result.add(match);
                if (result.size() == BookRecommendations.CANDIDATE_LIMIT) return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }
}
