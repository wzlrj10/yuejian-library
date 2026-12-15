package edu.campus.library;

import static edu.campus.library.RecommendationConversations.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
class RecommendationConversationStore {
    private static final int TURN_PAGE_SIZE = 25;
    private static final DirectionMenu NO_DIRECTIONS = new DirectionMenu(null, List.of(), Map.of());
    private static final String TURN_COLUMNS = """
            SELECT u.turn_no, u.text_body AS question, a.text_body AS answer, u.retrieval_query,
                u.category_id, u.available_only, u.is_refinement, a.result_json
            FROM recommendation_message u JOIN recommendation_message a
              ON a.conversation_id = u.conversation_id AND a.turn_no = u.turn_no AND a.speaker = 'A'
            JOIN recommendation_conversation c ON c.id = u.conversation_id
            WHERE u.conversation_id = :id AND c.owner_id = :owner AND u.speaker = 'U'
            """;
    private final LibrarySql sql;
    private final JdbcClient db;
    private final ObjectMapper json;

    RecommendationConversationStore(LibrarySql sql, ObjectMapper json) {
        this.sql = sql;
        this.db = sql.db;
        this.json = json;
    }

    PageResult<Summary> list(long owner, Window window) {
        var page = sql.page(window, "id, owner_id, title, latest_turn, updated_at",
                "FROM recommendation_conversation WHERE owner_id = :owner", "updated_at DESC, id DESC",
                Map.of("owner", owner), Row.class);
        return window.result(page.items().stream().map(Row::summary).toList(), page.totalItems());
    }

    Summary find(long owner, UUID id) {
        return find(owner, id, false);
    }

    private Summary find(long owner, UUID id, boolean forUpdate) {
        // Index lookup uses the globally unique id. Never return another reader's record.
        var row = db.sql("SELECT id, owner_id, title, latest_turn, updated_at FROM recommendation_conversation WHERE id = :id"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param("id", id.toString()).query(Row.class).optional().orElse(null);
        if (row != null && row.ownerId() != owner) throw missing();
        return row == null ? null : row.summary();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Detail detail(long owner, UUID id, Integer before) {
        var summary = find(owner, id);
        if (summary == null) throw missing();
        long cursor = before == null ? summary.latestTurn() + 1L : before;
        var newestFirst = db.sql(TURN_COLUMNS + " AND u.turn_no < :before ORDER BY u.turn_no DESC LIMIT :limit")
                .param("id", id.toString()).param("owner", owner).param("before", cursor)
                .param("limit", TURN_PAGE_SIZE + 1).query(this::stored).list();
        var turns = new ArrayList<>(newestFirst.subList(0, Math.min(TURN_PAGE_SIZE, newestFirst.size())));
        Collections.reverse(turns);
        var latest = newestFirst.isEmpty() ? null : newestFirst.get(0);
        var directions = latest != null && latest.number() == summary.latestTurn()
                ? directionMenu(owner, id, latest).directions() : List.<String>of();
        return new Detail(summary, visible(turns), newestFirst.size() > TURN_PAGE_SIZE, directions);
    }

    Stored byRequest(long owner, UUID id, UUID request) {
        return db.sql(TURN_COLUMNS + " AND u.request_id = :request")
                .param("id", id.toString()).param("owner", owner).param("request", request.toString())
                .query(this::stored).optional().orElse(null);
    }

    Stored turn(long owner, UUID id, int number) {
        return db.sql(TURN_COLUMNS + " AND u.turn_no = :number")
                .param("id", id.toString()).param("owner", owner).param("number", number)
                .query(this::stored).optional().orElseThrow(RecommendationConversations::missing);
    }

    DirectionMenu directionMenu(long owner, UUID id, Stored latest) {
        if (latest == null) return NO_DIRECTIONS;
        // A button click explores a sibling of the original directions, using the same initial question.
        var root = latest.refined() ? db.sql(TURN_COLUMNS
                        + " AND u.turn_no < :latest AND u.is_refinement = FALSE ORDER BY u.turn_no DESC LIMIT 1")
                .param("id", id.toString()).param("owner", owner).param("latest", latest.number())
                .query(this::stored).optional().orElse(null) : latest;
        if (root == null || root.effective() == null) return NO_DIRECTIONS;
        var options = root.result().items().stream().filter(item -> item.direction() != null).toList();
        if (options.isEmpty()) return NO_DIRECTIONS;
        var current = holdings(options.stream().map(BookRecommendations.Item::bookId).distinct().toList());
        var chosen = latest.refined() ? db.sql("""
                SELECT text_body FROM recommendation_message
                WHERE conversation_id = :id AND speaker = 'U' AND is_refinement = TRUE
                    AND turn_no > :root AND turn_no <= :latest
                """).param("id", id.toString()).param("root", root.number()).param("latest", latest.number())
                .query(String.class).list() : List.<String>of();
        var directions = new LinkedHashMap<String, Long>();
        options.stream()
                .filter(item -> {
                    var book = current.get(item.bookId());
                    return book != null && (!root.availableOnly() || book.stockAvailable() > 0);
                })
                .filter(item -> !chosen.contains(item.direction()))
                .forEach(item -> directions.putIfAbsent(item.direction(), item.bookId()));
        return new DirectionMenu(root.effective(), List.copyOf(directions.keySet()), Map.copyOf(directions));
    }

    @Transactional
    Reply append(long owner, UUID id, int expected, Input input, String query, String effective,
                 String answer, BookRecommendations.Result result) {
        var summary = find(owner, id, true);
        if (summary == null) {
            if (expected != 0) throw missing();
            db.sql("""
                    INSERT INTO recommendation_conversation(id, owner_id, title, latest_turn)
                    VALUES (:id, :owner, :title, 0)
                    """).param("id", id.toString()).param("owner", owner)
                    .param("title", trimTo(query.replaceAll("\\s+", " "), 60)).update();
        } else if (summary.latestTurn() != expected) {
            throw changed();
        }
        int number = expected + 1;
        var availableOnly = Boolean.TRUE.equals(input.availableOnly());
        var refined = Boolean.TRUE.equals(input.refinement());
        db.sql("""
                INSERT INTO recommendation_message(conversation_id, turn_no, speaker, text_body,
                    request_id, retrieval_query, category_id, available_only, is_refinement)
                VALUES (:id, :number, 'U', :text, :request, :effective, :category, :available, :refined)
                """).param("id", id.toString()).param("number", number).param("text", query)
                .param("request", input.requestId().toString()).param("effective", effective)
                .param("category", input.categoryId()).param("available", availableOnly).param("refined", refined).update();
        db.sql("""
                INSERT INTO recommendation_message(conversation_id, turn_no, speaker, text_body, result_json)
                VALUES (:id, :number, 'A', :answer, :result)
                """).param("id", id.toString()).param("number", number).param("answer", answer)
                .param("result", json.writeValueAsString(result)).update();
        db.sql("""
                UPDATE recommendation_conversation SET latest_turn = :number, updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND owner_id = :owner
                """).param("id", id.toString()).param("owner", owner).param("number", number).update();
        var stored = new Stored(number, query, answer, effective, input.categoryId(), availableOnly, refined, result);
        return reply(owner, find(owner, id), stored);
    }

    Reply reply(long owner, Summary summary, Stored turn) {
        var directions = turn.number() == summary.latestTurn()
                ? directionMenu(owner, summary.id(), turn).directions() : List.<String>of();
        return new Reply(summary, visible(List.of(turn)).get(0), directions);
    }

    void delete(long owner, UUID id) {
        if (db.sql("DELETE FROM recommendation_conversation WHERE id = :id AND owner_id = :owner")
                .param("id", id.toString()).param("owner", owner).update() == 0) throw missing();
    }

    private Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getInt("turn_no"), rs.getString("question"), rs.getString("answer"),
                rs.getString("retrieval_query"), rs.getObject("category_id", Long.class),
                rs.getBoolean("available_only"), rs.getBoolean("is_refinement"),
                json.readValue(rs.getString("result_json"), BookRecommendations.Result.class));
    }

    private List<Turn> visible(List<Stored> turns) {
        var ids = turns.stream().flatMap(turn -> turn.result().items().stream())
                .map(BookRecommendations.Item::bookId).distinct().toList();
        var live = holdings(ids);
        return turns.stream().map(turn -> new Turn(turn.number(), turn.question(), turn.answer(),
                turn.categoryId(), turn.availableOnly(), turn.refined(), turn.result().matchMode(), turn.result().mode(),
                turn.result().items().stream().map(item -> {
                    var current = live.get(item.bookId());
                    return current == null
                            ? new Card(item.bookId(), item.title(), item.author(), null, null, true,
                                    item.direction(), null, null, null)
                            : new Card(item.bookId(), current.title(), current.author(), current.coverPath(),
                                    current.stockAvailable(), false, item.direction(), item.reason(),
                                    item.evidenceField(), item.evidenceExcerpt());
                }).toList())).toList();
    }

    private Map<Long, Holding> holdings(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return db.sql("""
                SELECT id, title, author, cover_path, stock_available FROM book WHERE id IN (:ids) AND status = 'ACTIVE'
                """).param("ids", ids).query(Holding.class).list().stream()
                .collect(Collectors.toMap(Holding::id, Function.identity()));
    }

    record Stored(int number, String question, String answer, String effective, Long categoryId,
                  boolean availableOnly, boolean refined, BookRecommendations.Result result) {}
    private record Row(String id, long ownerId, String title, int latestTurn, java.sql.Timestamp updatedAt) {
        Summary summary() {
            return new Summary(UUID.fromString(id), title, latestTurn, updatedAt.toInstant());
        }
    }
    private record Holding(long id, String title, String author, String coverPath, int stockAvailable) {}
}
