package edu.campus.library;

import edu.campus.library.BookEmbeddings.IndexProfile;
import edu.campus.library.BookEmbeddings.IndexState;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "library.embedding", name = "enabled", havingValue = "true")
class BookIndexScheduling {}

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class BookIndexJobs {
    private static final Logger LOG = LoggerFactory.getLogger(BookIndexJobs.class);
    private static final Status QUEUED = new Status(IndexState.QUEUED, null);
    private final BookEmbeddings index;
    private final ObjectProvider<QwenEmbeddingClient> provider;
    private final ConcurrentHashMap<Long, Status> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolTaskExecutor worker = new ThreadPoolTaskExecutor();
    private String lastCatchUpFailure;

    BookIndexJobs(BookEmbeddings index, ObjectProvider<QwenEmbeddingClient> provider) {
        this.index = index;
        this.provider = provider;
        worker.setMaxPoolSize(1);
        worker.setQueueCapacity(32);
        worker.setThreadNamePrefix("book-index-");
        worker.initialize();
    }

    @GetMapping("/api/librarian/books/{id}/index-status")
    Status status(@PathVariable long id) {
        var state = index.status(IndexProfile.of(client()), id);
        if (state == IndexState.READY || state == IndexState.INELIGIBLE) return new Status(state, null);
        return jobs.getOrDefault(id, new Status(state, null));
    }

    @PostMapping("/api/librarian/books/{id}/reindex")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Status enqueue(@PathVariable long id) {
        var model = client();
        var state = index.status(IndexProfile.of(model), id);
        if (state == IndexState.INELIGIBLE) {
            throw ApiFailure.conflict("RAG_BOOK_INELIGIBLE", "Indexing requires an active book with summary or contents.");
        }
        if (state == IndexState.READY) return new Status(state, null);
        try {
            return jobs.compute(id, (bookId, previous) -> {
                if (previous != QUEUED) worker.execute(() -> refresh(model, bookId));
                return QUEUED;
            });
        } catch (TaskRejectedException failure) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RAG_INDEX_QUEUE_FULL", "Try again after indexing finishes.");
        }
    }

    private void refresh(QwenEmbeddingClient model, long bookId) {
        try {
            var result = index.refresh(model, bookId);
            if (result.failure() != null) {
                LOG.warn("Embedding refresh failed for book {}: {}", bookId, result.failure());
                jobs.replace(bookId, QUEUED, new Status(IndexState.FAILED, "RAG_MODEL_UNAVAILABLE"));
            } else if (result.changed() > 0) {
                jobs.replace(bookId, QUEUED, new Status(IndexState.FAILED, "RAG_BOOK_CHANGED"));
            } else {
                jobs.remove(bookId, QUEUED);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Embedding refresh failed for book {} ({})", bookId, failure.getClass().getSimpleName());
            jobs.replace(bookId, QUEUED, new Status(IndexState.FAILED, "RAG_INDEX_FAILED"));
        }
    }

    @Scheduled(initialDelay = 10_000, fixedDelay = 30_000)
    void catchUp() {
        var model = provider.getIfAvailable();
        if (model == null || worker.getActiveCount() != 0) return;
        try {
            worker.execute(() -> {
                var report = index.refreshPending(model);
                if (report.failure() != null && !report.failure().equals(lastCatchUpFailure)) {
                    LOG.warn("Background book indexing will retry: {}", report.failure());
                }
                lastCatchUpFailure = report.failure();
                if (report.saved() > 0) LOG.info("Background book indexing updated {} books.", report.saved());
            });
        } catch (TaskRejectedException ignored) {
            // The next scheduled pass can pick up anything left to index.
        }
    }

    private QwenEmbeddingClient client() {
        var model = provider.getIfAvailable();
        if (model == null) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RAG_NOT_AVAILABLE", "Book indexing is disabled.");
        }
        return model;
    }

    @PreDestroy
    void stop() {
        worker.shutdown();
    }

    record Status(IndexState state, String failureCode) {}
}
