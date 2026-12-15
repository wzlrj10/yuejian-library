package edu.campus.library;

import java.util.List;

interface RecommendationQueryPlanner {
    List<String> expand(String query);

    default List<Direction> explore(String query, List<String> catalogTerms) {
        return List.of();
    }

    /** An empty rewrite means the reader's latest message can stand on its own. */
    default String followUp(String query, String previousQuery, List<String> directions) {
        return "";
    }

    default List<Long> selectBooks(String query, List<CatalogChoice> candidates) {
        throw new Failure("Chat book selection is unavailable.");
    }

    record Direction(String label, String query, List<String> keywords) {}
    record CatalogChoice(long id, String title, String summary, String toc) {}

    class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
