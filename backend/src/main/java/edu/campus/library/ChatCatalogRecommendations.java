package edu.campus.library;

import static edu.campus.library.BookRecommendations.MatchMode.CHAT_ONLY;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

final class ChatCatalogRecommendations {
    private static final Logger LOG = LoggerFactory.getLogger(ChatCatalogRecommendations.class);
    private static final int CANDIDATE_LIMIT = 18;
    private static final Pattern TERMS = Pattern.compile("[a-z0-9]+(?:[+#]+)?|\\p{IsHan}+");
    private static final Set<String> COMMON = Set.of("我想", "想学", "想看", "想要", "推荐", "了解", "什么",
            "有没", "没有", "一本", "几本", "书籍", "相关", "适合", "and", "the", "with", "for", "of", "to");

    private ChatCatalogRecommendations() {}

    static BookRecommendations.Result select(Catalog catalog, RecommendationQueryPlanner planner,
                                             String query, long category, boolean availableOnly) {
        var requirements = CatalogDiscovery.intent(query);
        var candidates = catalog.recommendationBooks(category, availableOnly, null).stream()
                .filter(RecommendationTopic.evidenceFor(query))
                .filter(RecommendationTopic.supplementalScope(query))
                .filter(book -> CatalogDiscovery.permits(query, requirements, book)).toList();
        if (candidates.isEmpty()) return BookRecommendations.Result.of(CHAT_ONLY, List.of());

        var shortlist = shortlist(query, candidates);
        var byId = shortlist.stream().collect(Collectors.toMap(Book::id, Function.identity()));
        var choices = shortlist.stream().map(book -> new RecommendationQueryPlanner.CatalogChoice(book.id(),
                BookRecommendations.excerpt(book.title(), 64), BookRecommendations.excerpt(book.summary(), 64),
                BookRecommendations.excerpt(book.tocSummary(), 48))).toList();
        List<Long> ids;
        try {
            var selected = planner.selectBooks(query, choices);
            if (selected == null || selected.size() > BookRecommendations.RESULT_LIMIT
                    || selected.stream().anyMatch(id -> !byId.containsKey(id))) {
                LOG.warn("Chat book selection returned IDs outside the supplied candidates.");
                throw unavailable();
            }
            ids = selected.stream().distinct().toList();
        } catch (RecommendationQueryPlanner.Failure failure) {
            LOG.warn("Chat book selection failed: {}", failure.getMessage());
            throw unavailable();
        }

        var current = catalog.recommendationBooks(category, availableOnly, ids).stream()
                .collect(Collectors.toMap(Book::id, Function.identity()));
        var items = ids.stream().map(current::get)
                .filter(book -> book != null && book.contentVersion() == byId.get(book.id()).contentVersion())
                .map(BookRecommendations.Item::fromCatalog).toList();
        return BookRecommendations.Result.of(CHAT_ONLY, items);
    }

    private static List<Book> shortlist(String query, List<Book> books) {
        var terms = terms(query);
        var frequency = new HashMap<String, Integer>();
        var documents = books.stream().map(book -> {
            var title = terms(book.title());
            var toc = terms(book.tocSummary());
            var summary = terms(book.summary());
            terms.stream().filter(term -> title.contains(term) || toc.contains(term) || summary.contains(term))
                    .forEach(term -> frequency.merge(term, 1, Integer::sum));
            return new Document(book, title, toc, summary);
        }).toList();
        return documents.stream().sorted(Comparator.<Document>comparingDouble(doc -> terms.stream()
                        .mapToDouble(term -> {
                            int weight = doc.title().contains(term) ? 4 : doc.toc().contains(term) ? 3
                                    : doc.summary().contains(term) ? 2 : 0;
                            return weight * Math.log1p((double) books.size() / (1 + frequency.getOrDefault(term, 0)));
                        }).sum()).reversed()
                .thenComparingLong(doc -> doc.book().id())).limit(CANDIDATE_LIMIT).map(Document::book).toList();
    }

    private static Set<String> terms(String input) {
        var terms = new LinkedHashSet<String>();
        if (input == null) return terms;
        var matches = TERMS.matcher(Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        while (matches.find()) {
            String term = matches.group();
            if (Character.UnicodeScript.of(term.codePointAt(0)) == Character.UnicodeScript.HAN) {
                int[] chars = term.codePoints().toArray();
                for (int i = 1; i < chars.length; i++) terms.add(new String(chars, i - 1, 2));
            } else {
                terms.add(term);
            }
        }
        terms.removeAll(COMMON);
        return terms;
    }

    static ApiFailure unavailable() {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_CHAT_UNAVAILABLE",
                "Chat book selection is temporarily unavailable.");
    }

    private record Document(Book book, Set<String> title, Set<String> toc, Set<String> summary) {}
}
