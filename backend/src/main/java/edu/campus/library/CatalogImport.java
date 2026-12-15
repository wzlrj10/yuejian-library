package edu.campus.library;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("mysql")
@ConditionalOnProperty("library.import-catalog")
class CatalogImport implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogImport.class);
    private final Accounts accounts;
    private final Catalog catalog;
    private final LibrarySql sql;
    private final ObjectMapper json;
    private final Validator validator;
    private final Path source;
    private final String login;
    private final LibrarySettings settings;
    private final boolean importAccounts;
    private final String initialPassword;

    CatalogImport(Accounts accounts, Catalog catalog, LibrarySql sql, ObjectMapper json, Validator validator,
                  LibrarySettings settings, @Value("${library.import-catalog}") Path source,
                  @Value("${library.import-actor:librarian}") String login,
                  @Value("${library.import-accounts:false}") boolean importAccounts,
                  @Value("${LIBRARY_INITIAL_ACCOUNT_PASSWORD:}") String initialPassword) {
        this.accounts = accounts;
        this.catalog = catalog;
        this.sql = sql;
        this.json = json;
        this.validator = validator;
        this.source = source;
        this.login = login;
        this.settings = settings;
        this.importAccounts = importAccounts;
        this.initialPassword = initialPassword;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) throws Exception {
        if (importAccounts) provisionAccounts();
        long actor = accounts.byLogin(login)
                .filter(a -> a.role() == Role.LIBRARIAN && a.status() == AccountStatus.ENABLED)
                .orElseThrow(() -> new IllegalStateException("Catalog import needs an enabled librarian: " + login)).id();
        List<Group> groups;
        try (var input = Files.newInputStream(source)) {
            groups = json.readValue(input, new TypeReference<>() {});
        }
        var categories = new HashMap<String, Category>();
        catalog.categories().forEach(c -> categories.put(c.name(), c));
        Set<BookKey> seen = new HashSet<>();
        Set<String> seenCategories = new HashSet<>();
        int added = 0;
        int skipped = 0;
        int maxSort = categories.values().stream().mapToInt(Category::sortOrder).max().orElse(0);
        for (int groupIndex = 0; groupIndex < groups.size(); groupIndex++) {
            var group = groups.get(groupIndex);
            var categoryInput = new CategoryInput(group.category(), maxSort + (groupIndex + 1) * 10);
            if (!validator.validate(categoryInput).isEmpty() || !seenCategories.add(group.category().strip())) {
                throw new IllegalArgumentException("Invalid or duplicate import category at row " + (groupIndex + 1));
            }
            var category = categories.get(group.category().strip());
            if (category == null) category = catalog.createCategory(actor, categoryInput);
            for (int bookIndex = 0; bookIndex < group.books().size(); bookIndex++) {
                var book = group.books().get(bookIndex);
                var shelf = "A" + (groupIndex + 1) + "-" + (bookIndex + 1);
                var bookInput = new BookInput(category.id(), null, book.title(), book.author(), book.summary(),
                        book.tocSummary(), null, shelf, 0, BookStatus.ARCHIVED);
                if (!validator.validate(bookInput).isEmpty() || !seen.add(new BookKey(book.title().strip(), book.author().strip()))) {
                    throw new IllegalArgumentException("Invalid or duplicate import book at " + shelf);
                }
                boolean exists = sql.db.sql("SELECT COUNT(*) FROM book WHERE title = :title AND author = :author")
                        .param("title", book.title().strip()).param("author", book.author().strip())
                        .query(Long.class).single() > 0;
                if (exists) skipped++;
                else {
                    catalog.create(actor, bookInput);
                    added++;
                }
            }
        }
        LOG.info("Catalog import: {} added, {} existing books kept. New books require shelf and stock verification.", added, skipped);
    }

    private void provisionAccounts() {
        accounts.bootstrap();
        long admin = accounts.byLogin(settings.adminLogin()).filter(a -> a.role() == Role.ADMIN)
                .orElseThrow(() -> new IllegalStateException("Initialize the application administrator first.")).id();
        for (int i = 1; i <= 10; i++) {
            provision(admin, String.format(Locale.ROOT, "2026%04d", i), "学生 " + i, Role.STUDENT);
        }
        for (int i = 1; i <= 3; i++) {
            String login = i == 1 ? "librarian" : "librarian0" + i;
            provision(admin, login, "馆员 " + i, Role.LIBRARIAN);
        }
    }

    private void provision(long admin, String login, String name, Role role) {
        var existing = accounts.byLogin(login);
        if (existing.isPresent()) {
            if (existing.get().role() != role) {
                throw new IllegalStateException("Account import found a conflicting role for " + login);
            }
            return;
        }
        var input = new NewAccount(login, name, initialPassword, role);
        if (!validator.validate(input).isEmpty()) {
            throw new IllegalArgumentException("Set LIBRARY_INITIAL_ACCOUNT_PASSWORD to a valid temporary password.");
        }
        accounts.create(admin, input);
    }

    private record Group(String category, List<Title> books) {}
    private record Title(String title, String author, String summary, String tocSummary) {}
    private record BookKey(String title, String author) {}
}
