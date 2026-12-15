package edu.campus.library;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.StringJoiner;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Service
@RestController
class LoanAnalysis {
    private final LibrarySql sql;
    private final LibrarySettings settings;
    private final Clock clock;

    LoanAnalysis(LibrarySql sql, LibrarySettings settings, Clock clock) {
        this.sql = sql;
        this.settings = settings;
        this.clock = clock;
    }

    @GetMapping("/api/loan-analysis")
    Report report(@RequestParam(defaultValue = "30") int days) {
        if (days != 7 && days != 30) throw ApiFailure.invalid("Select a 7- or 30-day period.");
        var start = LocalDate.now(clock.withZone(settings.zone())).minusDays(days - 1L);
        var boundaries = IntStream.rangeClosed(0, days).mapToObj(i -> boundary(start.plusDays(i))).toList();
        var from = boundaries.get(0);
        var until = boundaries.get(days);
        long[] borrowed = dailyCounts("borrowed_at", boundaries);
        long[] returned = dailyCounts("returned_at", boundaries);
        var trend = IntStream.range(0, days)
                .mapToObj(i -> new Day(start.plusDays(i), borrowed[i], returned[i])).toList();
        var popularBooks = sql.db.sql("""
                SELECT b.id AS book_id, b.title, b.author, COUNT(*) AS borrow_count
                FROM loan l JOIN book b ON l.book_id = b.id
                WHERE l.borrowed_at >= :from AND l.borrowed_at < :until AND b.status = 'ACTIVE'
                GROUP BY b.id, b.title, b.author
                ORDER BY borrow_count DESC, b.id LIMIT 10
                """).param("from", from).param("until", until).query(PopularBook.class).list();
        var categories = sql.db.sql("""
                SELECT c.id AS category_id, c.name, COUNT(*) AS borrow_count
                FROM loan l JOIN book b ON l.book_id = b.id JOIN book_category c ON b.category_id = c.id
                WHERE l.borrowed_at >= :from AND l.borrowed_at < :until
                GROUP BY c.id, c.name ORDER BY borrow_count DESC, c.id
                """).param("from", from).param("until", until).query(CategoryCount.class).list();
        return new Report(days, settings.zone().getId(), trend.stream().mapToLong(Day::borrowed).sum(),
                trend.stream().mapToLong(Day::returned).sum(), trend, popularBooks, categories);
    }

    private long[] dailyCounts(String column, List<OffsetDateTime> boundaries) {
        int days = boundaries.size() - 1;
        // Compare UTC instants against local-day boundaries without applying a function to the indexed column.
        var counts = new StringJoiner(", ");
        for (int i = 0; i < days; i++) {
            counts.add("COUNT(CASE WHEN %s >= :day%d AND %s < :day%d THEN 1 END)"
                    .formatted(column, i, column, i + 1));
        }
        var statement = sql.db.sql("SELECT " + counts + " FROM loan WHERE " + column + " >= :day0 AND "
                + column + " < :day" + days);
        for (int i = 0; i <= days; i++) statement.param("day" + i, boundaries.get(i));
        return statement.query((rs, row) -> {
            var series = new long[days];
            for (int i = 0; i < days; i++) series[i] = rs.getLong(i + 1);
            return series;
        }).single();
    }

    private OffsetDateTime boundary(LocalDate day) {
        return day.atStartOfDay(settings.zone()).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    record Day(LocalDate date, long borrowed, long returned) {}
    record PopularBook(long bookId, String title, String author, long borrowCount) {}
    record CategoryCount(long categoryId, String name, long borrowCount) {}
    record Report(int days, String zone, long borrowedTotal, long returnedTotal, List<Day> trend,
                  List<PopularBook> popularBooks, List<CategoryCount> categories) {}
}
