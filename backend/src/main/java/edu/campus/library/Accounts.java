package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

enum Role { STUDENT, LIBRARIAN, ADMIN }

enum AccountStatus { ENABLED, DISABLED }

record AccountRow(long id, String loginName, String displayName, String passwordHash, Role role,
                  AccountStatus status, long authVersion) {
    AccountView view() {
        return new AccountView(id, loginName, displayName, role, status);
    }
}

record AccountView(long id, String loginName, String displayName, Role role, AccountStatus status) {}

record Signup(@NotBlank @Pattern(regexp = "[0-9]{6,20}") String loginName,
              @NotBlank @Size(max = 80) String displayName,
              @NotBlank @Size(min = 10, max = 72) String password, Destination destination) {}

record NewAccount(@NotBlank @Pattern(regexp = "[a-zA-Z0-9._-]{3,40}") String loginName,
                  @NotBlank @Size(max = 80) String displayName,
                  @NotBlank @Size(min = 10, max = 72) String password, @NotNull Role role) {}

record AccountChange(Role role, AccountStatus status) {}

record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
                      @NotBlank @Size(min = 10, max = 72) String newPassword) {}

record PasswordReset(@NotBlank @Size(min = 10, max = 72) String newPassword) {}

record AuditEntry(long id, long actorId, String action, String targetType, long targetId, String detail,
                  OffsetDateTime createdAt) {}

@Service
class Accounts {
    private static final String FIELDS = "id, login_name, display_name, password_hash, role, status, auth_version";
    private final LibrarySql sql;
    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final LibrarySettings settings;

    Accounts(LibrarySql sql, PasswordEncoder passwords, LibrarySettings settings) {
        this.sql = sql;
        this.db = sql.db;
        this.passwords = passwords;
        this.settings = settings;
    }

    Optional<AccountRow> byLogin(String login) {
        return db.sql("SELECT " + FIELDS + " FROM app_user WHERE login_name = :login")
                .param("login", normalize(login)).query(AccountRow.class).optional();
    }

    Optional<AccountRow> byId(long id) {
        return db.sql("SELECT " + FIELDS + " FROM app_user WHERE id = :id")
                .param("id", id).query(AccountRow.class).optional();
    }

    Optional<AccountRow> forToken(long id, String tokenId) {
        return db.sql("SELECT " + FIELDS + """
                 FROM app_user WHERE id = :id
                 AND NOT EXISTS (SELECT 1 FROM revoked_jwt WHERE token_id = :token)
                """).param("id", id).param("token", tokenId).query(AccountRow.class).optional();
    }

    AccountRow lock(long id) {
        return db.sql("SELECT " + FIELDS + " FROM app_user WHERE id = :id FOR UPDATE")
                .param("id", id).query(AccountRow.class).optional()
                .orElseThrow(() -> ApiFailure.missing("Account not found."));
    }

    @Transactional
    AccountRow register(Signup request) {
        if (!settings.registrationEnabled()) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "REGISTRATION_DISABLED", "Contact the library for an account.");
        }
        checkReserved(request.loginName());
        long id = add(request.loginName(), request.displayName(), request.password(), Role.STUDENT);
        return byId(id).orElseThrow();
    }

    @Transactional
    AccountView create(long actor, NewAccount request) {
        checkAssignable(request.role());
        checkReserved(request.loginName());
        long id = add(request.loginName(), request.displayName(), request.password(), request.role());
        sql.audit(actor, "ACCOUNT_CREATED", "ACCOUNT", id, request.role().name());
        return byId(id).orElseThrow().view();
    }

    @Transactional
    AccountView change(long actor, long id, AccountChange change) {
        if (change.role() == null && change.status() == null) {
            throw ApiFailure.invalid("Supply a role or status.");
        }
        var existing = lock(id);
        checkAssignable(existing.role());
        var role = change.role() == null ? existing.role() : change.role();
        var status = change.status() == null ? existing.status() : change.status();
        checkAssignable(role);
        if (role == existing.role() && status == existing.status()) {
            return existing.view();
        }
        if (role != existing.role() && db.sql("""
                SELECT COUNT(*) FROM loan WHERE student_id = :id AND returned_at IS NULL
                """).param("id", id).query(Long.class).single() != 0) {
            throw ApiFailure.conflict("ACCOUNT_HAS_OPEN_LOANS", "Return open loans before changing this role.");
        }
        db.sql("""
                UPDATE app_user SET role = :role, status = :status, auth_version = auth_version + 1 WHERE id = :id
                """).param("role", role.name()).param("status", status.name()).param("id", id).update();
        sql.audit(actor, "ACCOUNT_CHANGED", "ACCOUNT", id, role + "/" + status);
        return byId(id).orElseThrow().view();
    }

    @Transactional
    void changePassword(LibraryPrincipal principal, PasswordChange change) {
        var account = lock(principal.account().id());
        if (!principal.stillValid(account)) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Sign in again.");
        }
        if (change.currentPassword().getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(change.currentPassword(), account.passwordHash())) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INCORRECT", "Current password is incorrect.");
        }
        replacePassword(account.id(), change.newPassword());
        sql.audit(account.id(), "PASSWORD_CHANGED", "ACCOUNT", account.id(), null);
    }

    @Transactional
    void resetPassword(long actor, long id, PasswordReset reset) {
        checkAssignable(lock(id).role());
        replacePassword(id, reset.newPassword());
        sql.audit(actor, "PASSWORD_RESET", "ACCOUNT", id, null);
    }

    private void replacePassword(long id, String password) {
        db.sql("""
                UPDATE app_user SET password_hash = :password, auth_version = auth_version + 1 WHERE id = :id
                """).param("password", encodePassword(password)).param("id", id).update();
    }

    PageResult<AccountView> list(String query, boolean studentsOnly, Window window) {
        String from = """
                FROM app_user WHERE (:students = FALSE OR role = 'STUDENT')
                AND (LOWER(login_name) LIKE :q ESCAPE '!' OR LOWER(display_name) LIKE :q ESCAPE '!')
                """;
        return sql.page(window, "id, login_name, display_name, role, status", from, "id DESC",
                Map.of("students", studentsOnly, "q", LibrarySql.contains(normalize(query))), AccountView.class);
    }

    PageResult<AuditEntry> audit(Window window) {
        return sql.page(window, "*", "FROM audit_log", "id DESC", Map.of(), AuditEntry.class);
    }

    void bootstrap() {
        if (settings.adminPassword().isBlank()) {
            return;
        }
        var current = byLogin(settings.adminLogin());
        if (current.isPresent()) {
            if (current.get().role() != Role.ADMIN) {
                throw new IllegalStateException("The configured administrator login is already in use.");
            }
            return;
        }
        if (!settings.adminLogin().matches("[a-zA-Z][a-zA-Z0-9._-]{2,39}")
                || settings.adminPassword().length() < 10) {
            throw new IllegalStateException("Invalid administrator bootstrap configuration.");
        }
        if (db.sql("SELECT COUNT(*) FROM app_user WHERE role = 'ADMIN'").query(Long.class).single() == 0) {
            add(settings.adminLogin(), "System administrator", settings.adminPassword(), Role.ADMIN);
        }
    }

    private long add(String login, String name, String password, Role role) {
        return sql.insert(db.sql("""
                INSERT INTO app_user(login_name, display_name, password_hash, role)
                VALUES (:login, :name, :password, :role)
                """).param("login", normalize(login)).param("name", name.strip())
                .param("password", encodePassword(password)).param("role", role.name()));
    }

    private String encodePassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG", "Password is limited to 72 UTF-8 bytes.");
        }
        return passwords.encode(password);
    }

    private void checkReserved(String login) {
        if (normalize(login).equals(normalize(settings.adminLogin()))) {
            throw ApiFailure.conflict("LOGIN_RESERVED", "That login is reserved.");
        }
    }

    private static void checkAssignable(Role role) {
        if (role == Role.ADMIN) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "ADMIN_PROTECTED", "The administrator cannot be managed here.");
        }
    }

    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }
}

@Configuration
class AccountBootstrap {
    @Bean
    ApplicationRunner initializeAdmin(Accounts accounts) {
        return args -> accounts.bootstrap();
    }
}

@RestController
class AccountController {
    private final Accounts accounts;

    AccountController(Accounts accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/api/admin/users")
    PageResult<AccountView> users(@RequestParam(defaultValue = "") String q,
                                @RequestParam(defaultValue = "0") int page,
                                @RequestParam(defaultValue = "20") int size) {
        return accounts.list(q, false, new Window(page, size));
    }

    @PostMapping("/api/admin/users")
    @ResponseStatus(HttpStatus.CREATED)
    AccountView create(@AuthenticationPrincipal LibraryPrincipal actor, @Valid @RequestBody NewAccount request) {
        return accounts.create(actor.account().id(), request);
    }

    @PatchMapping("/api/admin/users/{id}")
    AccountView change(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id,
                       @RequestBody AccountChange request) {
        return accounts.change(actor.account().id(), id, request);
    }

    @PutMapping("/api/admin/users/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id,
                       @Valid @RequestBody PasswordReset reset) {
        accounts.resetPassword(actor.account().id(), id, reset);
    }

    @GetMapping("/api/admin/audit-logs")
    PageResult<AuditEntry> audit(@RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return accounts.audit(new Window(page, size));
    }

    @GetMapping("/api/librarian/students")
    PageResult<AccountView> students(@RequestParam(defaultValue = "") String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size) {
        return accounts.list(q, true, new Window(page, size));
    }
}
