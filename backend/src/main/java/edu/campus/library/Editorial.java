package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

enum PickSource { MANUAL, POPULAR, DISCOVERY }
record DailyPick(long bookId, String title, String author, String coverPath, int stockAvailable, String note,
                 int sortOrder, PickSource source, Long borrowCount) {}
record PickInput(@NotBlank @Size(max = 240) String note, @PositiveOrZero int sortOrder) {}
record Announcement(long id, String title, String body, OffsetDateTime publishedAt, OffsetDateTime updatedAt) {}
record AnnouncementInput(@NotBlank @Size(max = 140) String title, @NotBlank @Size(max = 6000) String body,
                         Boolean published) {}
record AnnouncementVisibility(@NotNull Boolean published) {}

@Service
class Editorial {
    private static final int POPULAR_DAYS = 30;
    private static final int AUTOMATIC_LIMIT = 6;

    private final LibrarySql sql;
    private final JdbcClient db;
    private final Catalog catalog;
    private final Clock clock;
    private final LibrarySettings settings;

    Editorial(LibrarySql sql, Catalog catalog, Clock clock, LibrarySettings settings) {
        this.sql = sql;
        this.db = sql.db;
        this.catalog = catalog;
        this.clock = clock;
        this.settings = settings;
    }

    LocalDate today() {
        return LocalDate.now(clock.withZone(settings.zone()));
    }

    List<DailyPick> picks(LocalDate date, boolean all) {
        return db.sql("""
                SELECT b.id AS book_id, b.title, b.author, b.cover_path, b.stock_available, p.note, p.sort_order,
                       'MANUAL' AS source, NULL AS borrow_count
                FROM daily_pick p JOIN book b ON b.id = p.book_id
                WHERE p.pick_date = :day AND (:allBooks = TRUE OR b.status = 'ACTIVE')
                ORDER BY p.sort_order, b.id
                """).param("day", date).param("allBooks", all).query(DailyPick.class).list();
    }

    @Transactional(readOnly = true)
    List<DailyPick> todayPicks() {
        var now = clock.instant().atOffset(ZoneOffset.UTC);
        var day = now.atZoneSameInstant(settings.zone()).toLocalDate();
        var manual = picks(day, false);
        if (!manual.isEmpty()) return manual;

        var start = day.minusDays(POPULAR_DAYS - 1L).atStartOfDay(settings.zone()).toOffsetDateTime()
                .withOffsetSameInstant(ZoneOffset.UTC);
        var popular = db.sql("""
                SELECT b.id AS book_id, b.title, b.author, b.cover_path, b.stock_available,
                       NULL AS note, 0 AS sort_order, 'POPULAR' AS source, recent.borrow_count
                FROM book b JOIN (
                    SELECT book_id, COUNT(*) AS borrow_count, MAX(borrowed_at) AS last_borrowed
                    FROM loan WHERE borrowed_at >= :start AND borrowed_at <= :now
                    GROUP BY book_id
                ) recent ON recent.book_id = b.id
                WHERE b.status = 'ACTIVE' AND b.stock_available > 0
                ORDER BY recent.borrow_count DESC, recent.last_borrowed DESC, b.id
                LIMIT :maxBooks
                """).param("start", start).param("now", now).param("maxBooks", AUTOMATIC_LIMIT)
                .query(DailyPick.class).list();
        if (!popular.isEmpty()) return popular;

        return db.sql("""
                SELECT b.id AS book_id, b.title, b.author, b.cover_path, b.stock_available,
                       NULL AS note, 0 AS sort_order, 'DISCOVERY' AS source, NULL AS borrow_count
                FROM book b
                WHERE b.status = 'ACTIVE' AND b.stock_available > 0
                ORDER BY b.created_at DESC, b.id DESC LIMIT :maxBooks
                """).param("maxBooks", AUTOMATIC_LIMIT).query(DailyPick.class).list();
    }

    @Transactional
    void savePick(long actor, LocalDate date, long bookId, PickInput input) {
        if (catalog.lock(bookId).status() != BookStatus.ACTIVE) {
            throw ApiFailure.conflict("BOOK_ARCHIVED", "Only active books can be recommended.");
        }
        if (db.sql("""
                UPDATE daily_pick SET note = :note, sort_order = :sort WHERE pick_date = :day AND book_id = :id
                """).param("note", input.note().strip()).param("sort", input.sortOrder())
                .param("day", date).param("id", bookId).update() == 0) {
            db.sql("""
                    INSERT INTO daily_pick(pick_date, book_id, note, sort_order) VALUES (:day, :id, :note, :sort)
                    """).param("day", date).param("id", bookId).param("note", input.note().strip())
                    .param("sort", input.sortOrder()).update();
        }
        sql.audit(actor, "PICK_SAVED", "BOOK", bookId, date.toString());
    }

    @Transactional
    void removePick(long actor, LocalDate date, long bookId) {
        catalog.lock(bookId);
        if (db.sql("DELETE FROM daily_pick WHERE pick_date = :day AND book_id = :id")
                .param("day", date).param("id", bookId).update() != 0) {
            sql.audit(actor, "PICK_REMOVED", "BOOK", bookId, date.toString());
        }
    }

    PageResult<Announcement> announcements(boolean all, Window window) {
        return sql.page(window, "*", "FROM announcement WHERE (:allRows = TRUE OR published_at IS NOT NULL)",
                (all ? "updated_at" : "published_at") + " DESC, id DESC", Map.of("allRows", all), Announcement.class);
    }

    Announcement announcement(long id, boolean all) {
        return db.sql("""
                SELECT * FROM announcement WHERE id = :id AND (:allRows = TRUE OR published_at IS NOT NULL)
                """).param("id", id).param("allRows", all).query(Announcement.class).optional()
                .orElseThrow(() -> ApiFailure.missing("Announcement not found."));
    }

    @Transactional
    Announcement create(long actor, AnnouncementInput input) {
        boolean published = Boolean.TRUE.equals(input.published());
        long id = sql.insert(db.sql("""
                INSERT INTO announcement(title, body, published_at)
                VALUES (:title, :body, CASE WHEN :published THEN CURRENT_TIMESTAMP ELSE NULL END)
                """).param("title", input.title().strip()).param("body", input.body().strip())
                .param("published", published));
        sql.audit(actor, "ANNOUNCEMENT_CREATED", "ANNOUNCEMENT", id, "published=" + published);
        return announcement(id, true);
    }

    @Transactional
    Announcement update(long actor, long id, AnnouncementInput input) {
        if (db.sql("""
                UPDATE announcement SET title = :title, body = :body, updated_at = CURRENT_TIMESTAMP,
                  published_at = CASE :published WHEN TRUE THEN COALESCE(published_at, CURRENT_TIMESTAMP)
                                                 WHEN FALSE THEN NULL ELSE published_at END
                WHERE id = :id
                """).param("title", input.title().strip()).param("body", input.body().strip())
                .param("published", input.published(), Types.BOOLEAN).param("id", id).update() == 0) {
            throw ApiFailure.missing("Announcement not found.");
        }
        sql.audit(actor, "ANNOUNCEMENT_UPDATED", "ANNOUNCEMENT", id,
                input.published() == null ? "content" : "published=" + input.published());
        return announcement(id, true);
    }

    @Transactional
    Announcement setVisibility(long actor, long id, boolean published) {
        int changed = db.sql("""
                UPDATE announcement SET updated_at = CURRENT_TIMESTAMP,
                  published_at = CASE WHEN :published THEN CURRENT_TIMESTAMP ELSE NULL END
                WHERE id = :id AND (:published <> (published_at IS NOT NULL))
                """).param("published", published).param("id", id).update();
        if (changed != 0) {
            sql.audit(actor, published ? "ANNOUNCEMENT_PUBLISHED" : "ANNOUNCEMENT_WITHDRAWN", "ANNOUNCEMENT", id, null);
        }
        return announcement(id, true);
    }
}

@RestController
class EditorialController {
    private final Editorial editorial;

    EditorialController(Editorial editorial) {
        this.editorial = editorial;
    }

    @GetMapping("/api/daily-picks")
    List<DailyPick> today() {
        return editorial.todayPicks();
    }

    @GetMapping({"/api/librarian/daily-picks/{date}", "/api/admin/daily-picks/{date}"})
    List<DailyPick> managedPicks(@PathVariable LocalDate date) {
        return editorial.picks(date, true);
    }

    @PutMapping({"/api/librarian/daily-picks/{date}/{bookId}", "/api/admin/daily-picks/{date}/{bookId}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void savePick(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable LocalDate date,
                  @PathVariable @Positive long bookId, @Valid @RequestBody PickInput input) {
        editorial.savePick(actor.account().id(), date, bookId, input);
    }

    @DeleteMapping({"/api/librarian/daily-picks/{date}/{bookId}", "/api/admin/daily-picks/{date}/{bookId}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removePick(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable LocalDate date,
                    @PathVariable @Positive long bookId) {
        editorial.removePick(actor.account().id(), date, bookId);
    }

    @GetMapping("/api/announcements")
    PageResult<Announcement> announcements(@RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return editorial.announcements(false, new Window(page, size));
    }

    @GetMapping("/api/announcements/{id}")
    Announcement announcement(@PathVariable long id) {
        return editorial.announcement(id, false);
    }

    @GetMapping("/api/librarian/announcements")
    PageResult<Announcement> managedAnnouncements(@RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        return editorial.announcements(true, new Window(page, size));
    }

    @PostMapping("/api/librarian/announcements")
    @ResponseStatus(HttpStatus.CREATED)
    Announcement create(@AuthenticationPrincipal LibraryPrincipal actor, @Valid @RequestBody AnnouncementInput input) {
        return editorial.create(actor.account().id(), input);
    }

    @PutMapping("/api/librarian/announcements/{id}")
    Announcement update(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable long id,
                        @Valid @RequestBody AnnouncementInput input) {
        return editorial.update(actor.account().id(), id, input);
    }

    @PatchMapping("/api/librarian/announcements/{id}")
    Announcement setVisibility(@AuthenticationPrincipal LibraryPrincipal actor, @PathVariable @Positive long id,
                               @Valid @RequestBody AnnouncementVisibility input) {
        return editorial.setVisibility(actor.account().id(), id, input.published());
    }
}
