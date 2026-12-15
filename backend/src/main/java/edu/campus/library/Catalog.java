package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

enum BookStatus { ACTIVE, ARCHIVED }
enum SearchField { ALL, TITLE, AUTHOR, ISBN }
enum SearchMode { EXACT, FUZZY }

record Category(long id, String name, int sortOrder) {}
record CategoryInput(@NotBlank @Size(max = 60) String name, @PositiveOrZero int sortOrder) {}

interface BookText {
    String title();
    String summary();
    String tocSummary();
}

record Book(long id, long categoryId, String isbn, String title, String author, String summary, String tocSummary,
            String coverPath, String shelfLocation, int stockTotal, int stockAvailable, BookStatus status,
            long contentVersion) implements BookText {}

record BookInput(@NotNull @Positive Long categoryId, @Size(max = 30) String isbn,
                 @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 140) String author,
                 @Size(max = 4000) String summary, @Size(max = 4000) String tocSummary,
                 @Size(max = 500) String coverPath, @NotBlank @Size(max = 80) String shelfLocation,
                 @NotNull @PositiveOrZero Integer stockTotal, @NotNull BookStatus status) {}

@Service
class Catalog {
    static final String FIELDS = """
            id, category_id, isbn, title, author, summary, toc_summary, cover_path, shelf_location,
            stock_total, stock_available, status, content_version
            """;
    private final LibrarySql sql;
    private final JdbcClient db;

    Catalog(LibrarySql sql) {
        this.sql = sql;
        this.db = sql.db;
    }

    List<Category> categories() {
        return db.sql("SELECT * FROM book_category ORDER BY sort_order, id").query(Category.class).list();
    }

    boolean categoryExists(long id) {
        return db.sql("SELECT 1 FROM book_category WHERE id = :id")
                .param("id", id).query(Integer.class).optional().isPresent();
    }

    @Transactional
    Category createCategory(long actor, CategoryInput input) {
        var name = input.name().strip();
        long id = sql.insert(db.sql("INSERT INTO book_category(name, sort_order) VALUES (:name, :sort)")
                .param("name", name).param("sort", input.sortOrder()));
        sql.audit(actor, "CATEGORY_CREATED", "CATEGORY", id, null);
        return new Category(id, name, input.sortOrder());
    }

    @Transactional
    Category updateCategory(long actor, long id, CategoryInput input) {
        var name = input.name().strip();
        if (db.sql("UPDATE book_category SET name = :name, sort_order = :sort WHERE id = :id")
                .param("name", name).param("sort", input.sortOrder()).param("id", id).update() == 0) {
            throw ApiFailure.missing("Category not found.");
        }
        sql.audit(actor, "CATEGORY_UPDATED", "CATEGORY", id, null);
        return new Category(id, name, input.sortOrder());
    }

    @Transactional
    void deleteCategory(long actor, long id) {
        try {
            if (db.sql("DELETE FROM book_category WHERE id = :id").param("id", id).update() == 0) {
                throw ApiFailure.missing("Category not found.");
            }
        } catch (DataIntegrityViolationException e) {
            throw ApiFailure.conflict("CATEGORY_IN_USE", "Move books out of this category before deleting it.");
        }
        sql.audit(actor, "CATEGORY_DELETED", "CATEGORY", id, null);
    }

    PageResult<Book> search(String rawQuery, SearchField field, SearchMode mode, long category, boolean all,
                            Window window) {
        String q = rawQuery.strip().toLowerCase(Locale.ROOT);
        if (q.length() > 200 || category < 0) {
            throw ApiFailure.invalid("Invalid keyword or category.");
        }
        String isbn = canonicalIsbn(q);
        if (field == SearchField.ISBN && !q.isEmpty() && isbn == null) {
            throw ApiFailure.invalid("Enter a valid ISBN-10 or ISBN-13.");
        }
        String operator = mode == SearchMode.EXACT ? " = :text" : " LIKE :text ESCAPE '!'";
        String predicate = switch (field) {
            case TITLE -> "LOWER(title)" + operator;
            case AUTHOR -> "LOWER(author)" + operator;
            case ISBN -> "isbn = :isbn";
            case ALL -> "LOWER(title)" + operator + " OR LOWER(author)" + operator + " OR isbn = :isbn";
        };
        String from = """
                FROM book WHERE (:allBooks = TRUE OR status = 'ACTIVE')
                AND (:category = 0 OR category_id = :category) AND (:empty = TRUE OR (
                """ + predicate + "))";
        return sql.page(window, FIELDS, from, "id DESC", Map.of(
                "allBooks", all, "category", category, "empty", q.isEmpty(),
                "text", mode == SearchMode.EXACT ? q : LibrarySql.contains(q),
                "isbn", isbn == null ? "" : isbn), Book.class);
    }

    List<Book> exactActiveTitles(String title, long category, boolean availableOnly, int limit) {
        return db.sql("SELECT " + FIELDS + """
                FROM book WHERE status = 'ACTIVE' AND LOWER(title) = :title
                    AND (:category = 0 OR category_id = :category)
                    AND (:availableOnly = FALSE OR stock_available > 0)
                ORDER BY (stock_available > 0) DESC, id DESC LIMIT :limit
                """).param("title", title.toLowerCase(Locale.ROOT)).param("category", category)
                .param("availableOnly", availableOnly).param("limit", limit).query(Book.class).list();
    }

    List<Book> recommendationBooks(long category, boolean availableOnly, List<Long> ids) {
        if (ids != null && ids.isEmpty()) return List.of();
        var query = db.sql("SELECT " + FIELDS + """
                FROM book WHERE status = 'ACTIVE' AND (:category = 0 OR category_id = :category)
                    AND (:availableOnly = FALSE OR stock_available > 0)
                """ + (ids == null ? "" : " AND id IN (:ids)"))
                .param("category", category).param("availableOnly", availableOnly);
        return (ids == null ? query : query.param("ids", ids)).query(Book.class).list();
    }

    Book get(long id, boolean all) {
        return db.sql("SELECT " + FIELDS + " FROM book WHERE id = :id AND (:allBooks = TRUE OR status = 'ACTIVE')")
                .param("id", id).param("allBooks", all).query(Book.class).optional()
                .orElseThrow(() -> ApiFailure.missing("Book not found."));
    }

    Book lock(long id) {
        return db.sql("SELECT " + FIELDS + " FROM book WHERE id = :id FOR UPDATE")
                .param("id", id).query(Book.class).optional().orElseThrow(() -> ApiFailure.missing("Book not found."));
    }

    @Transactional
    Book create(long actor, BookInput input) {
        checkCategory(input.categoryId());
        long id = sql.insert(fields(db.sql("""
                INSERT INTO book(category_id, isbn, title, author, summary, toc_summary, cover_path,
                    shelf_location, stock_total, status, stock_available)
                VALUES (:category, :isbn, :title, :author, :summary, :toc, :cover, :shelf, :total, :status, :total)
                """), input));
        sql.audit(actor, "BOOK_CREATED", "BOOK", id, input.status() + "/stock=" + input.stockTotal());
        return get(id, true);
    }

    @Transactional
    Book update(long actor, long id, BookInput input) {
        checkCategory(input.categoryId());
        var old = lock(id);
        int borrowed = old.stockTotal() - old.stockAvailable();
        if (input.stockTotal() < borrowed) {
            throw ApiFailure.conflict("STOCK_BELOW_BORROWED", "Total stock cannot be less than the number on loan.");
        }
        fields(db.sql("""
                UPDATE book SET category_id = :category, isbn = :isbn, title = :title, author = :author,
                    summary = :summary, toc_summary = :toc, cover_path = :cover, shelf_location = :shelf,
                    stock_total = :total, status = :status, stock_available = :available,
                    content_version = content_version + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                """), input).param("available", input.stockTotal() - borrowed).param("id", id).update();
        sql.audit(actor, "BOOK_UPDATED", "BOOK", id,
                old.status() + "/" + old.stockTotal() + " -> " + input.status() + "/" + input.stockTotal());
        return get(id, true);
    }

    private void checkCategory(long categoryId) {
        if (db.sql("SELECT id FROM book_category WHERE id = :id FOR UPDATE")
                .param("id", categoryId).query(Long.class).optional().isEmpty()) {
            throw ApiFailure.missing("Category not found.");
        }
    }

    private static JdbcClient.StatementSpec fields(JdbcClient.StatementSpec statement, BookInput input) {
        String isbn = canonicalIsbn(input.isbn());
        if (input.isbn() != null && !input.isbn().isBlank() && isbn == null) {
            throw ApiFailure.invalid("Enter a valid ISBN-10 or ISBN-13.");
        }
        return statement.param("category", input.categoryId()).param("isbn", isbn)
                .param("title", input.title().strip()).param("author", input.author().strip())
                .param("summary", input.summary()).param("toc", input.tocSummary()).param("cover", input.coverPath())
                .param("shelf", input.shelfLocation().strip()).param("total", input.stockTotal())
                .param("status", input.status().name());
    }

    static String canonicalIsbn(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (value.matches("[0-9]{9}[0-9X]")) {
            int sum = 0;
            for (int i = 0; i < 10; i++) {
                sum += (value.charAt(i) == 'X' ? 10 : value.charAt(i) - '0') * (10 - i);
            }
            if (sum % 11 != 0) {
                return null;
            }
            String base = "978" + value.substring(0, 9);
            return base + isbnCheck(base);
        }
        return value.matches("97[89][0-9]{10}") && isbnCheck(value) == value.charAt(12) - '0' ? value : null;
    }

    private static int isbnCheck(String value) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (value.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return (10 - sum % 10) % 10;
    }
}

@RestController
class CatalogController {
    private final Catalog catalog;

    CatalogController(Catalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/categories")
    List<Category> categories() {
        return catalog.categories();
    }

    @GetMapping("/api/books")
    PageResult<Book> books(@RequestParam(defaultValue = "") String q,
                          @RequestParam(defaultValue = "ALL") SearchField field,
                          @RequestParam(defaultValue = "FUZZY") SearchMode mode,
                          @RequestParam(defaultValue = "0") long categoryId,
                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return catalog.search(q, field, mode, categoryId, false, new Window(page, size));
    }

    @GetMapping("/api/librarian/books")
    PageResult<Book> managedBooks(@RequestParam(defaultValue = "") String q,
                                 @RequestParam(defaultValue = "ALL") SearchField field,
                                 @RequestParam(defaultValue = "FUZZY") SearchMode mode,
                                 @RequestParam(defaultValue = "0") long categoryId,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return catalog.search(q, field, mode, categoryId, true, new Window(page, size));
    }

    @GetMapping("/api/books/{id}")
    Book book(@PathVariable long id) {
        return catalog.get(id, false);
    }

    @GetMapping("/api/librarian/books/{id}")
    Book managedBook(@PathVariable long id) {
        return catalog.get(id, true);
    }

    @PostMapping("/api/librarian/books")
    @ResponseStatus(HttpStatus.CREATED)
    Book create(@AuthenticationPrincipal LibraryPrincipal actor, @Valid @RequestBody BookInput input) {
        return catalog.create(actor.account().id(), input);
    }

    @PutMapping("/api/librarian/books/{id}")
    Book update(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id,
                @Valid @RequestBody BookInput input) {
        return catalog.update(actor.account().id(), id, input);
    }

    @PostMapping("/api/librarian/categories")
    @ResponseStatus(HttpStatus.CREATED)
    Category category(@AuthenticationPrincipal LibraryPrincipal actor, @Valid @RequestBody CategoryInput input) {
        return catalog.createCategory(actor.account().id(), input);
    }

    @PutMapping("/api/librarian/categories/{id}")
    Category category(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id,
                      @Valid @RequestBody CategoryInput input) {
        return catalog.updateCategory(actor.account().id(), id, input);
    }

    @DeleteMapping("/api/librarian/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteCategory(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id) {
        catalog.deleteCategory(actor.account().id(), id);
    }
}
