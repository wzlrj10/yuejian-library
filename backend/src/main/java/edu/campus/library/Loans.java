package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

record Checkout(@NotNull @Positive Long studentId, @NotNull @Positive Long bookId, @NotNull UUID checkoutRequestId) {}
record SelfCheckout(@NotNull @Positive Long bookId, @NotNull UUID checkoutRequestId) {}
record LoanKey(long id, long studentId, long bookId, long checkoutBy) {}
enum LoanState { BORROWED, OVERDUE, RETURNED }

record LoanView(long id, long studentId, String studentName, long bookId, String bookTitle, long checkoutBy,
                OffsetDateTime borrowedAt, OffsetDateTime dueAt, OffsetDateTime returnedAt, Long returnedBy,
                LoanState state) {}

@Service
class Loans {
    private static final String LOAN_COLUMNS = """
            l.id, l.student_id, u.display_name AS student_name, l.book_id, b.title AS book_title,
            l.checkout_by, l.borrowed_at, l.due_at, l.returned_at, l.returned_by,
            CASE WHEN l.returned_at IS NOT NULL THEN 'RETURNED'
                 WHEN l.due_at < :now THEN 'OVERDUE' ELSE 'BORROWED' END AS state
            """;
    private static final String LOAN_FROM = "FROM loan l JOIN app_user u ON u.id = l.student_id JOIN book b ON b.id = l.book_id";
    private final LibrarySql sql;
    private final JdbcClient db;
    private final Accounts accounts;
    private final Catalog catalog;
    private final TransactionTemplate transactions;
    private final LibrarySettings settings;
    private final Clock clock;

    Loans(LibrarySql sql, Accounts accounts, Catalog catalog, TransactionTemplate transactions,
          LibrarySettings settings, Clock clock) {
        this.sql = sql;
        this.db = sql.db;
        this.accounts = accounts;
        this.catalog = catalog;
        this.transactions = transactions;
        this.settings = settings;
        this.clock = clock;
    }

    LoanView checkout(long actor, Checkout request) {
        try {
            return transactions.execute(transaction -> issue(actor, request));
        } catch (DuplicateKeyException e) {
            // Recheck after rollback: a request ID may have raced on entirely different rows.
            var previous = byRequest(request.checkoutRequestId());
            if (previous.isPresent()) {
                return replay(previous.get(), actor, request);
            }
            throw e;
        }
    }

    private LoanView issue(long actor, Checkout request) {
        var previous = byRequest(request.checkoutRequestId());
        if (previous.isPresent()) {
            return replay(previous.get(), actor, request);
        }
        var student = accounts.lock(request.studentId());
        var book = catalog.lock(request.bookId());
        previous = byRequest(request.checkoutRequestId());
        if (previous.isPresent()) {
            return replay(previous.get(), actor, request);
        }
        if (student.role() != Role.STUDENT || student.status() != AccountStatus.ENABLED) {
            throw ApiFailure.conflict("STUDENT_INELIGIBLE", "An enabled student account is required.");
        }
        if (book.status() != BookStatus.ACTIVE) {
            throw ApiFailure.conflict("BOOK_ARCHIVED", "This book is not available for checkout.");
        }
        if (book.stockAvailable() == 0) {
            throw ApiFailure.conflict("NO_STOCK", "No copies are currently available.");
        }
        var now = now();
        if (countOpen(student.id(), " AND active_book_id = :book",
                statement -> statement.param("book", book.id())) != 0) {
            throw ApiFailure.conflict("ALREADY_BORROWED", "This student already has this book.");
        }
        if (countOpen(student.id(), "", statement -> statement) >= settings.loanLimit()) {
            throw ApiFailure.conflict("LOAN_LIMIT", "The student has reached the loan limit.");
        }
        if (countOpen(student.id(), " AND due_at < :now", statement -> statement.param("now", now)) != 0) {
            throw ApiFailure.conflict("HAS_OVERDUE", "Return overdue books before checking out new ones.");
        }
        long id = sql.insert(db.sql("""
                INSERT INTO loan(student_id, book_id, checkout_by, checkout_request_id, borrowed_at, due_at, active_book_id)
                VALUES (:student, :book, :actor, :request, :now, :due, :book)
                """).param("student", student.id()).param("book", book.id()).param("actor", actor)
                .param("request", requestKey(request.checkoutRequestId())).param("now", now).param("due", now.plusDays(settings.loanDays())));
        adjustStock(book.id(), -1);
        sql.audit(actor, "CHECKOUT", "LOAN", id, null);
        return get(id, 0);
    }

    @Transactional
    LoanView returnBook(long actor, long id) {
        return completeReturn(actor, id, 0);
    }

    @Transactional
    LoanView returnOwnBook(long studentId, long id) {
        return completeReturn(studentId, id, studentId);
    }

    private LoanView completeReturn(long actor, long id, long ownerId) {
        var key = db.sql("""
                SELECT id, student_id, book_id, checkout_by FROM loan
                WHERE id = :id AND (:owner = 0 OR student_id = :owner)
                """).param("id", id).param("owner", ownerId).query(LoanKey.class).optional()
                .orElseThrow(() -> ApiFailure.missing("Loan not found."));
        var student = accounts.lock(key.studentId());
        if (ownerId != 0 && (student.role() != Role.STUDENT || student.status() != AccountStatus.ENABLED)) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Sign in with an enabled student account.");
        }
        catalog.lock(key.bookId());
        if (db.sql("""
                UPDATE loan SET returned_at = :now, returned_by = :actor, active_book_id = NULL
                WHERE id = :id AND returned_at IS NULL
                """).param("now", now()).param("actor", actor).param("id", id).update() != 0) {
            adjustStock(key.bookId(), 1);
            sql.audit(actor, "RETURN", "LOAN", id, null);
        }
        return get(id, ownerId);
    }

    LoanView get(long id, long studentId) {
        return db.sql("SELECT " + LOAN_COLUMNS + LOAN_FROM + " WHERE l.id = :id AND (:student = 0 OR l.student_id = :student)")
                .param("now", now()).param("id", id).param("student", studentId).query(LoanView.class).optional()
                .orElseThrow(() -> ApiFailure.missing("Loan not found."));
    }

    Optional<LoanView> currentLoan(long studentId, long bookId) {
        return db.sql("SELECT " + LOAN_COLUMNS + LOAN_FROM + " WHERE l.student_id = :student AND l.active_book_id = :book")
                .param("now", now()).param("student", studentId).param("book", bookId).query(LoanView.class).optional();
    }

    PageResult<LoanView> list(long studentId, String q, LoanState state, Window window) {
        String stateFilter = switch (state == null ? "" : state.name()) {
            case "BORROWED" -> " AND l.returned_at IS NULL AND l.due_at >= :now";
            case "OVERDUE" -> " AND l.returned_at IS NULL AND l.due_at < :now";
            case "RETURNED" -> " AND l.returned_at IS NOT NULL";
            default -> "";
        };
        String from = LOAN_FROM + " " + """
                WHERE (:student = 0 OR l.student_id = :student)
                AND (u.login_name LIKE :q ESCAPE '!' OR LOWER(b.title) LIKE :q ESCAPE '!')
                """ + stateFilter;
        return sql.page(window, LOAN_COLUMNS, from, "l.borrowed_at DESC, l.id DESC", Map.of(
                "now", now(), "student", studentId,
                "q", LibrarySql.contains(q.strip().toLowerCase(java.util.Locale.ROOT))), LoanView.class);
    }

    private long countOpen(long student, String filter,
                           java.util.function.UnaryOperator<JdbcClient.StatementSpec> arguments) {
        return arguments.apply(db.sql("SELECT COUNT(*) FROM loan WHERE student_id = :student AND returned_at IS NULL"
                + filter).param("student", student)).query(Long.class).single();
    }

    private void adjustStock(long book, int delta) {
        db.sql("UPDATE book SET stock_available = stock_available + :delta WHERE id = :id")
                .param("delta", delta).param("id", book).update();
    }

    private Optional<LoanKey> byRequest(UUID requestId) {
        return db.sql("SELECT id, student_id, book_id, checkout_by FROM loan WHERE checkout_request_id = :key")
                .param("key", requestKey(requestId)).query(LoanKey.class).optional();
    }

    private Object requestKey(UUID requestId) {
        return settings.textCheckoutUuid() ? requestId.toString() : requestId;
    }

    private LoanView replay(LoanKey key, long actor, Checkout request) {
        if (actor != key.checkoutBy() || request.studentId() != key.studentId() || request.bookId() != key.bookId()) {
            throw ApiFailure.conflict("REQUEST_ID_REUSED", "This request ID was used for a different checkout.");
        }
        return get(key.id(), 0);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }
}

@RestController
class LoanController {
    private final Loans loans;

    LoanController(Loans loans) {
        this.loans = loans;
    }

    @PostMapping("/api/librarian/loans")
    LoanView checkout(@AuthenticationPrincipal LibraryPrincipal actor, @Valid @RequestBody Checkout request) {
        return loans.checkout(actor.account().id(), request);
    }

    @PostMapping("/api/librarian/loans/{id}/return")
    LoanView returnBook(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id) {
        return loans.returnBook(actor.account().id(), id);
    }

    @GetMapping("/api/librarian/loans")
    PageResult<LoanView> loans(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) LoanState state,
                              @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return loans.list(0, q, state, new Window(page, size));
    }

    @GetMapping("/api/librarian/loans/{id}")
    LoanView managed(@PathVariable long id) {
        return loans.get(id, 0);
    }

    @GetMapping("/api/me/loans")
    PageResult<LoanView> mine(@AuthenticationPrincipal LibraryPrincipal student,
                             @RequestParam(required = false) LoanState state, @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "20") int size) {
        return loans.list(student.account().id(), "", state, new Window(page, size));
    }

    @PostMapping("/api/me/loans")
    LoanView borrow(@AuthenticationPrincipal LibraryPrincipal student, @Valid @RequestBody SelfCheckout request) {
        long studentId = student.account().id();
        return loans.checkout(studentId, new Checkout(studentId, request.bookId(), request.checkoutRequestId()));
    }

    @PostMapping("/api/me/loans/{id}/return")
    LoanView returnMine(@AuthenticationPrincipal LibraryPrincipal student, @PathVariable long id) {
        return loans.returnOwnBook(student.account().id(), id);
    }

    @GetMapping("/api/me/loans/current/{bookId}")
    ResponseEntity<LoanView> current(@AuthenticationPrincipal LibraryPrincipal student, @PathVariable long bookId) {
        return loans.currentLoan(student.account().id(), bookId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/api/me/loans/{id}")
    LoanView mine(@AuthenticationPrincipal LibraryPrincipal student, @PathVariable long id) {
        return loans.get(id, student.account().id());
    }

}
