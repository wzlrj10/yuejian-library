package edu.campus.library;

import java.util.List;

interface RecommendationGenerator {
    List<Suggestion> generate(String query, List<Candidate> candidates);

    record Candidate(long bookId, String title, String author, String summary, String tocSummary) {}

    record Suggestion(long bookId, String reason, BookRecommendations.EvidenceField evidenceField, String evidenceExcerpt) {}

    class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
