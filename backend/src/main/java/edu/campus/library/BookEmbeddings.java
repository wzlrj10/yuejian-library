package edu.campus.library;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class BookEmbeddings {
    private static final String ACTIVE_BOOKS = """
            FROM book b JOIN book_category c ON b.category_id = c.id
            """;
    private static final String CURRENT_INDEX = """
            book_embedding i ON i.book_id = b.id AND i.index_key = :indexKey
                AND i.content_version = b.content_version AND i.category_id = b.category_id
                AND i.category_name_snapshot = c.name
                AND i.embedding_model = :model AND i.dimensions = :dimensions
                AND OCTET_LENGTH(i.embedding) = i.dimensions * 4
            """;
    private static final String SEARCHABLE = ACTIVE_BOOKS + " JOIN " + CURRENT_INDEX + """
            WHERE b.status = 'ACTIVE' AND (:category = 0 OR c.id = :category)
                AND (:availableOnly = FALSE OR b.stock_available > 0)
            """;
    private static final String CANDIDATE_FIELDS = """
            SELECT b.id AS book_id, c.id AS category_id, c.name AS category_name, b.content_version,
                   b.title, b.author, b.cover_path, b.stock_available, b.summary, b.toc_summary, i.embedding
            """;
    private static final String DOCUMENT_FIELDS = """
            SELECT b.id, b.content_version, c.id AS category_id, c.name AS category_name,
                   b.title, b.author, b.summary, b.toc_summary, b.status, (i.book_id IS NOT NULL) AS indexed,
                   EXISTS (SELECT 1 FROM book_embedding prev WHERE prev.book_id = b.id) AS has_previous
            """;

    private final JdbcClient db;
    private final TransactionTemplate transactions;

    BookEmbeddings(LibrarySql sql, TransactionTemplate transactions) {
        this.db = sql.db;
        this.transactions = transactions;
    }

    IndexReport refresh(QwenEmbeddingClient client) {
        return refresh(client, 0);
    }

    IndexReport refresh(QwenEmbeddingClient client, long bookId) {
        return refresh(client, bookId, Integer.MAX_VALUE);
    }

    IndexReport refreshPending(QwenEmbeddingClient client) {
        return refresh(client, 0, QwenEmbeddingClient.BATCH_LIMIT);
    }

    private IndexReport refresh(QwenEmbeddingClient client, long bookId, int limit) {
        var profile = IndexProfile.of(client);
        var active = documents(profile, """
                WHERE b.status = 'ACTIVE' AND (:bookId = 0 OR b.id = :bookId) ORDER BY b.id
                """, bookId).list();
        var eligible = active.stream().filter(Document::eligible).toList();
        var pending = eligible.stream().filter(document -> !document.indexed()).toList();
        int end = Math.min(limit, pending.size());
        int saved = 0;
        int changed = 0;
        for (int start = 0; start < end; start += QwenEmbeddingClient.BATCH_LIMIT) {
            var batch = pending.subList(start, Math.min(start + QwenEmbeddingClient.BATCH_LIMIT, end));
            var texts = batch.stream().map(Document::text).toList();
            List<float[]> vectors;
            try {
                vectors = client.embed(texts, QwenEmbeddingClient.TextType.DOCUMENT);
            } catch (QwenEmbeddingClient.Failure failure) {
                return new IndexReport(active.size(), eligible.size(), eligible.size() - pending.size(), saved, changed,
                        pending.size() - start, failure.getMessage());
            }
            for (int index = 0; index < batch.size(); index++) {
                if (save(profile, batch.get(index), texts.get(index), encode(vectors.get(index)))) saved++;
                else changed++;
            }
        }
        return new IndexReport(active.size(), eligible.size(), eligible.size() - pending.size(), saved, changed,
                pending.size() - end, null);
    }

    boolean available(IndexProfile profile, long categoryId, boolean availableOnly) {
        return search(db.sql("SELECT 1 " + SEARCHABLE + " LIMIT 1"), profile, categoryId, availableOnly)
                .query(Integer.class).optional().isPresent();
    }

    List<IndexedBook> candidates(IndexProfile profile, long categoryId, boolean availableOnly) {
        return search(db.sql(CANDIDATE_FIELDS + SEARCHABLE), profile, categoryId, availableOnly)
                .query(IndexedBook.class).list();
    }

    List<IndexedBook> currentBooks(IndexProfile profile, long categoryId, boolean availableOnly, List<Long> bookIds) {
        return search(db.sql(CANDIDATE_FIELDS + SEARCHABLE + " AND b.id IN (:bookIds)"),
                profile, categoryId, availableOnly).param("bookIds", bookIds).query(IndexedBook.class).list();
    }

    IndexState status(IndexProfile profile, long bookId) {
        var document = documents(profile, "WHERE b.id = :bookId", bookId).optional()
                .orElseThrow(() -> ApiFailure.missing("Book not found."));
        if (document.status() != BookStatus.ACTIVE || !document.eligible()) return IndexState.INELIGIBLE;
        if (document.indexed()) return IndexState.READY;
        return document.hasPrevious() ? IndexState.STALE : IndexState.ELIGIBLE;
    }

    private JdbcClient.MappedQuerySpec<Document> documents(IndexProfile profile, String conditions, long bookId) {
        return bind(db.sql(DOCUMENT_FIELDS + ACTIVE_BOOKS + " LEFT JOIN " + CURRENT_INDEX + conditions), profile)
                .param("bookId", bookId).query(Document.class);
    }

    private boolean save(IndexProfile profile, Document document, String source, byte[] vector) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // Match the lock order used by catalog edits: category before book.
            var categoryName = db.sql("SELECT name FROM book_category WHERE id = :id FOR UPDATE")
                    .param("id", document.categoryId()).query(String.class).optional();
            if (categoryName.filter(document.categoryName()::equals).isEmpty()) return false;
            var current = db.sql("""
                    SELECT content_version, category_id, status FROM book WHERE id = :id FOR UPDATE
                    """).param("id", document.id()).query(BookRevision.class).optional();
            if (current.filter(revision -> revision.matches(document)).isEmpty()) return false;

            int updated = values(db.sql("""
                    UPDATE book_embedding
                    SET content_version = :version, category_id = :categoryId, category_name_snapshot = :categoryName,
                        embedding_model = :model, dimensions = :dimensions, embedding = :vector, source_text = :source,
                        indexed_at = CURRENT_TIMESTAMP
                    WHERE book_id = :bookId AND index_key = :indexKey
                    """), profile, document, source, vector).update();
            if (updated == 0) {
                values(db.sql("""
                        INSERT INTO book_embedding(book_id, index_key, content_version, category_id,
                            category_name_snapshot, embedding_model, dimensions, embedding, source_text)
                        VALUES (:bookId, :indexKey, :version, :categoryId, :categoryName,
                            :model, :dimensions, :vector, :source)
                        """), profile, document, source, vector).update();
            }
            return true;
        }));
    }

    private static JdbcClient.StatementSpec values(JdbcClient.StatementSpec statement, IndexProfile profile,
                                                    Document document, String source, byte[] vector) {
        return bind(statement, profile).param("bookId", document.id()).param("version", document.contentVersion())
                .param("categoryId", document.categoryId()).param("categoryName", document.categoryName())
                .param("source", source).param("vector", vector);
    }

    private static JdbcClient.StatementSpec search(JdbcClient.StatementSpec statement, IndexProfile profile,
                                                    long categoryId, boolean availableOnly) {
        return bind(statement, profile).param("category", categoryId).param("availableOnly", availableOnly);
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, IndexProfile profile) {
        return statement.param("indexKey", profile.key()).param("model", profile.model())
                .param("dimensions", profile.dimensions());
    }

    static byte[] encode(float[] values) {
        var buffer = ByteBuffer.allocate(values.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        buffer.asFloatBuffer().put(values);
        return buffer.array();
    }

    static float[] decode(byte[] values) {
        var vector = new float[values.length / Float.BYTES];
        ByteBuffer.wrap(values).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector);
        return vector;
    }

    static String sourceText(String title, String author, String categoryName, String summary, String tocSummary) {
        return Stream.of("书名：" + title, "作者：" + author, "分类：" + categoryName,
                        hasText(summary) ? "简介：" + summary.strip() : null,
                        hasText(tocSummary) ? "目录：" + tocSummary.strip() : null)
                .filter(Objects::nonNull).collect(Collectors.joining("\n"));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    record IndexReport(int active, int eligible, int current, int saved, int changed, int pending, String failure) {}

    enum IndexState { ELIGIBLE, QUEUED, READY, STALE, FAILED, INELIGIBLE }

    record IndexProfile(String key, String model, int dimensions) {
        static IndexProfile of(QwenEmbeddingClient client) {
            var identity = "qwen-ai:dashscope:catalog-v1:" + client.dimensions() + ":" + client.model();
            try {
                var hash = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
                return new IndexProfile(HexFormat.of().formatHex(hash), client.model(), client.dimensions());
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 unavailable.", exception);
            }
        }
    }

    record IndexedBook(long bookId, long categoryId, String categoryName, long contentVersion,
                       String title, String author, String coverPath, int stockAvailable,
                       String summary, String tocSummary, byte[] embedding) implements BookText {
        boolean sameRevision(IndexedBook book) {
            return contentVersion == book.contentVersion && categoryId == book.categoryId
                    && categoryName.equals(book.categoryName);
        }
    }

    private record Document(long id, long contentVersion, long categoryId, String categoryName, String title,
                            String author, String summary, String tocSummary, BookStatus status, boolean indexed,
                            boolean hasPrevious) {
        boolean eligible() {
            return hasText(summary) || hasText(tocSummary);
        }

        String text() {
            return sourceText(title, author, categoryName, summary, tocSummary);
        }
    }

    private record BookRevision(long contentVersion, long categoryId, BookStatus status) {
        boolean matches(Document document) {
            return status == BookStatus.ACTIVE && contentVersion == document.contentVersion()
                    && categoryId == document.categoryId();
        }
    }
}

@Component
@Profile("mysql")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.ANY)
@ConditionalOnProperty(name = "library.embedding.build-index", havingValue = "true")
class RejectIndexBuildInServer implements ApplicationRunner {
    @Override
    public void run(ApplicationArguments args) {
        throw new IllegalStateException("Run the index build with --spring.main.web-application-type=none.");
    }
}

@Component
@Profile("mysql")
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "library.embedding.build-index", havingValue = "true")
class BuildBookIndex implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(BuildBookIndex.class);
    private final BookEmbeddings index;
    private final ObjectProvider<QwenEmbeddingClient> provider;

    BuildBookIndex(BookEmbeddings index, ObjectProvider<QwenEmbeddingClient> provider) {
        this.index = index;
        this.provider = provider;
    }

    @Override
    public void run(ApplicationArguments args) {
        var client = provider.getIfAvailable();
        if (client == null) throw new IllegalStateException("Set LIBRARY_EMBEDDING_ENABLED=true to build the index.");
        var report = index.refresh(client);
        LOG.info("Book embeddings: active={}, eligible={}, current={}, saved={}, changed={}, pending={}",
                report.active(), report.eligible(), report.current(), report.saved(), report.changed(), report.pending());
        if (report.failure() != null) throw new IllegalStateException(report.failure());
    }
}
