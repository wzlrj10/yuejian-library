package edu.campus.library;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class RecommendationRateLimit {
    private final Clock clock;
    private final int requestsPerMinute;
    private final Map<String, Integer> counts = new HashMap<>();
    private long window = Long.MIN_VALUE;

    RecommendationRateLimit(Clock clock, @Value("${library.embedding.requests-per-minute}") int requestsPerMinute) {
        if (requestsPerMinute < 1) throw new IllegalArgumentException("Recommendation rate limit must be positive.");
        this.clock = clock;
        this.requestsPerMinute = requestsPerMinute;
    }

    synchronized void charge(String account) {
        long minute = Math.floorDiv(clock.instant().getEpochSecond(), 60);
        if (minute != window) {
            counts.clear();
            window = minute;
        }
        int count = counts.getOrDefault(account, 0);
        if (count >= requestsPerMinute) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMIT", "Try again in the next minute.");
        }
        counts.put(account, count + 1);
    }
}
