package edu.campus.library;

import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

final class ApiFailure extends RuntimeException {
    final HttpStatus status;
    final String code;

    ApiFailure(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    static ApiFailure missing(String detail) {
        return new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", detail);
    }

    static ApiFailure conflict(String code, String detail) {
        return new ApiFailure(HttpStatus.CONFLICT, code, detail);
    }

    static ApiFailure invalid(String detail) {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_INPUT", detail);
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ApiFailure.class)
    ProblemDetail failure(ApiFailure failure) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(failure.status, failure.getMessage());
        problem.setProperty("code", failure.code);
        return problem;
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail duplicate() {
        return failure(ApiFailure.conflict("DUPLICATE", "A record with this value already exists."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidFields(MethodArgumentNotValidException exception) {
        var problem = failure(ApiFailure.invalid("Check the submitted fields."));
        problem.setProperty("fields", exception.getFieldErrors().stream()
                .map(error -> error.getField()).distinct().toList());
        return problem;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class})
    ProblemDetail invalidRequest() {
        return failure(ApiFailure.invalid("Check the data format and allowed values."));
    }
}

record Window(int page, int size) {
    Window {
        if (page < 0 || size < 1 || size > 100) {
            throw ApiFailure.invalid("page must be non-negative and size must be between 1 and 100.");
        }
    }

    long offset() {
        return (long) page * size;
    }

    <T> PageResult<T> result(List<T> rows, long totalItems) {
        long totalPages = totalItems / size + (totalItems % size == 0 ? 0 : 1);
        return new PageResult<>(rows, page, size, page + 1L < totalPages, totalItems, totalPages);
    }
}

record PageResult<T>(List<T> items, int page, int size, boolean hasNext, long totalItems, long totalPages) {
}

@Component
class LibrarySql {
    final JdbcClient db;
    private final TransactionTemplate paginationReads;

    LibrarySql(JdbcClient db, PlatformTransactionManager transactions) {
        this.db = db;
        this.paginationReads = new TransactionTemplate(transactions);
        paginationReads.setReadOnly(true);
        paginationReads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    <T> PageResult<T> page(Window window, String columns, String from, String orderBy, Map<String, ?> parameters,
                           Class<T> type) {
        return paginationReads.execute(transaction -> {
            long total = db.sql("SELECT COUNT(*) " + from).params(parameters).query(Long.class).single();
            if (window.offset() >= total) return window.result(List.of(), total);
            var rows = db.sql("SELECT " + columns + " " + from + " ORDER BY " + orderBy + " LIMIT :limit OFFSET :offset")
                    .params(parameters).param("limit", window.size()).param("offset", window.offset()).query(type).list();
            return window.result(rows, total);
        });
    }

    long insert(JdbcClient.StatementSpec statement) {
        var key = new GeneratedKeyHolder();
        statement.update(key, "id");
        return key.getKey().longValue();
    }

    void audit(long actorId, String action, String type, long targetId, String detail) {
        db.sql("""
                INSERT INTO audit_log(actor_id, action, target_type, target_id, detail)
                VALUES (:actor, :action, :type, :target, :detail)
                """).param("actor", actorId).param("action", action).param("type", type)
                .param("target", targetId).param("detail", detail).update();
    }

    static String contains(String input) {
        return "%" + input.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
