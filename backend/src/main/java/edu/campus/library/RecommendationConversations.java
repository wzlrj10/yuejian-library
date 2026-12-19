package edu.campus.library;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recommendations/conversations")
class RecommendationConversationApi {
    private final RecommendationConversations history;

    RecommendationConversationApi(RecommendationConversations history) {
        this.history = history;
    }

    @GetMapping
    PageResult<RecommendationConversations.Summary> list(@AuthenticationPrincipal LibraryPrincipal reader,
                                                          @RequestParam(defaultValue = "0") int page) {
        return history.list(reader.account().id(), new Window(page, 24));
    }

    @GetMapping("/{id}")
    RecommendationConversations.Detail detail(@AuthenticationPrincipal LibraryPrincipal reader,
                                               @PathVariable UUID id, @RequestParam(required = false) Integer before) {
        if (before != null && before < 1) throw ApiFailure.invalid("Invalid message cursor.");
        return history.detail(reader.account().id(), id, before);
    }

    @PostMapping("/{id}/turns")
    RecommendationConversations.Reply send(@AuthenticationPrincipal LibraryPrincipal reader,
                                            @PathVariable UUID id,
                                            @Valid @RequestBody RecommendationConversations.Input input) {
        return history.send(reader, id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal LibraryPrincipal reader, @PathVariable UUID id) {
        history.delete(reader.account().id(), id);
    }
}

@Service
class RecommendationConversations {
    private static final Pattern NEW_TOPIC = Pattern.compile("^(?:换个(?:话题|主题)|换个方向|换个领域)[，,:：。\\s]+");
    private static final Pattern RELATIVE = Pattern.compile(
            "^(?:那(?:么|就)?[，,\\s]*)?(?:有没有|有|想要|找|推荐|来|要|再来|再找|再推荐)?\\s*"
            + "(?:更|稍微|再)?\\s*(?:进阶|高级|深入|基础|入门|简单|实用)(?:一点|点|一些)?"
            + "(?:的)?(?:书|书籍|内容|知识|资料|推荐)?(?:呢|吗|吧)?[。？?！!\\s]*$");
    private static final Pattern CONTINUATION = Pattern.compile(
            "^(?:那|刚才|上一|上面|前面|这些|那些|再|继续|换一|还有|重点|主要|具体|我会|我已经|我学过|我懂|想看)");
    private static final Pattern NON_BOOK = Pattern.compile(
            "^(?:(?:你好|您好|嗨|哈喽|谢谢|谢了|好的|好|行|嗯|可以)[，,。！!？?\\s]*)+$");

    private final RecommendationConversationStore store;
    private final BookRecommendations retrieval;
    private final ObjectProvider<RecommendationQueryPlanner> planners;
    private final RecommendationRateLimit contextLimit;
    private final ConcurrentHashMap<UUID, Boolean> inFlight = new ConcurrentHashMap<>();

    RecommendationConversations(RecommendationConversationStore store, BookRecommendations retrieval,
                                ObjectProvider<RecommendationQueryPlanner> planners, RecommendationRateLimit contextLimit) {
        this.store = store;
        this.retrieval = retrieval;
        this.planners = planners;
        this.contextLimit = contextLimit;
    }

    PageResult<Summary> list(long owner, Window window) {
        return store.list(owner, window);
    }

    Detail detail(long owner, UUID id, Integer before) {
        return store.detail(owner, id, before);
    }

    void delete(long owner, UUID id) {
        store.delete(owner, id);
    }

    Reply send(LibraryPrincipal reader, UUID id, Input input) {
        String query = BookRecommendations.validatedQuery(input.query());
        long owner = reader.account().id();
        var summary = store.find(owner, id);
        if (summary == null && input.expectedTurn() != 0) throw missing();
        var replay = summary == null ? null : store.byRequest(owner, id, input.requestId());
        if (replay != null) return replay(owner, summary, replay, query, input);
        if (inFlight.putIfAbsent(id, true) != null) {
            throw ApiFailure.conflict("CONVERSATION_BUSY", "Another question is still being processed.");
        }
        try {
            summary = store.find(owner, id);
            if (summary == null && input.expectedTurn() != 0) throw missing();
            if (summary != null) {
                replay = store.byRequest(owner, id, input.requestId());
                if (replay != null) return replay(owner, summary, replay, query, input);
            }
            int latest = summary == null ? 0 : summary.latestTurn();
            if (latest != input.expectedTurn()) throw changed();
            var previous = latest == 0 ? null : store.turn(owner, id, latest);
            var menu = store.directionMenu(owner, id, previous);
            var effective = resolve(query, Boolean.TRUE.equals(input.refinement()), previous, menu, reader.getUsername(), input.mode());
            var result = recommend(reader, input, query, effective, menu);
            var text = replyText(result, input, query);
            return store.append(owner, id, latest, input, query, effective, text, result);
        } finally {
            inFlight.remove(id);
        }
    }

    private BookRecommendations.Result recommend(LibraryPrincipal reader, Input input, String query, String effective, DirectionMenu menu) {
        if (effective == null) {
            return BookRecommendations.Result.of(BookRecommendations.MatchMode.CLARIFY, List.of()).withMode(input.mode());
        }
        var search = new BookRecommendations.Input(effective, input.categoryId(), input.availableOnly(), input.mode());
        if (menu.directions().contains(query)) {
            return retrieval.recommendDirection(search, reader::getUsername, menu.context(), query, menu.representatives().get(query));
        }
        return retrieval.recommend(search, reader::getUsername);
    }

    private Reply replay(long owner, Summary summary, RecommendationConversationStore.Stored turn, String query, Input input) {
        if (!turn.question().equals(query) || turn.number() != input.expectedTurn() + 1L
                || !Objects.equals(turn.categoryId(), input.categoryId())
                || turn.availableOnly() != Boolean.TRUE.equals(input.availableOnly())
                || turn.refined() != Boolean.TRUE.equals(input.refinement())
                || turn.result().mode() != input.mode()) {
            throw ApiFailure.conflict("CONVERSATION_REQUEST_REUSED", "This request identifier was used for a different message.");
        }
        return store.reply(owner, summary, turn);
    }

    private String resolve(String query, boolean refinement, RecommendationConversationStore.Stored previous,
                           DirectionMenu menu, String login, BookRecommendations.Mode mode) {
        var result = previous == null ? null : previous.result();
        var directions = menu.directions();
        String context = previous == null || result.matchMode() == BookRecommendations.MatchMode.CLARIFY
                || result.matchMode() == BookRecommendations.MatchMode.EXACT_TITLE ? null : previous.effective();
        if (directions.contains(query)) return addContext(menu.context(), "具体想了解" + query);
        if (refinement) throw changed();
        var newTopic = NEW_TOPIC.matcher(query);
        if (newTopic.find() && newTopic.end() < query.length()) return query.substring(newTopic.end()).strip();
        if (NON_BOOK.matcher(query).matches()) return null;
        if (RELATIVE.matcher(query).matches()) return context == null ? null : addContext(context, query);
        if (context == null || RecommendationTitleLookup.requestedTitle(query) != null
                || query.length() > 100 || (query.length() > 18 && !CONTINUATION.matcher(query).find())
                || query.matches("^我?想(?:学|读|找).+")) return query;
        var planner = mode == BookRecommendations.Mode.VECTOR_ONLY ? null : planners.getIfAvailable();
        if (planner != null) {
            // Context resolution is also rate limited, including when the following retrieval can return early.
            contextLimit.charge("conversation:" + login);
            try {
                String rewrite = planner.followUp(query, context, directions);
                if (rewrite != null && !rewrite.isBlank() && rewrite.length() <= 300
                        && rewrite.indexOf('《') == -1 && rewrite.indexOf('》') == -1) {
                    return BookRecommendations.validatedQuery(rewrite);
                }
            } catch (RecommendationQueryPlanner.Failure | ApiFailure ignored) {
                // Treat the original message as independent rather than carrying an uncertain topic forward.
            }
        }
        return query;
    }

    private static String addContext(String context, String query) {
        if (query.length() >= 299) return query;
        return trimTo(context, 300 - query.length() - 1) + "，" + query;
    }

    static String trimTo(String text, int units) {
        if (text.length() <= units) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(units - 1)) ? units - 1 : units).stripTrailing();
    }

    private static String replyText(BookRecommendations.Result result, Input input, String query) {
        if (result.matchMode() == BookRecommendations.MatchMode.CLARIFY) {
            return "你想读哪类书，或者想通过阅读解决什么问题？可以补充主题、已有基础，或一个想了解的方向。";
        }
        if (result.items().isEmpty()) {
            return Boolean.TRUE.equals(input.availableOnly()) ? "没有找到匹配且当前可借的书。可以放宽筛选或换个方向。"
                    : result.matchMode() == BookRecommendations.MatchMode.EXACT_TITLE ? "当前筛选下没有找到这本书。"
                    : "没有找到符合这次需求的馆藏。可以补充具体主题，或换一种说法。";
        }
        if (result.matchMode() == BookRecommendations.MatchMode.EXACT_TITLE) return "在馆藏中找到了同名图书。";
        if (Boolean.TRUE.equals(input.refinement())) {
            return "「" + query + "」方向找到了 " + result.items().size() + " 本相关馆藏。";
        }
        if (result.items().stream().anyMatch(book -> book.direction() != null)) {
            if (result.items().size() == 1) {
                return "我找到了一个有馆藏支持的方向。你想看看这个方向的书吗？";
            }
            return "我找到了几个有馆藏支持的方向。你更想了解哪一块？";
        }
        return "找到了 " + result.items().size() + " 本相关馆藏。你也可以告诉我想要的难度或更具体的方向。";
    }

    static ApiFailure missing() {
        return ApiFailure.missing("Conversation not found.");
    }

    static ApiFailure changed() {
        return ApiFailure.conflict("CONVERSATION_CHANGED", "The conversation has changed. Please reload it before sending.");
    }

    record Input(@NotNull UUID requestId, @NotNull @PositiveOrZero Integer expectedTurn,
                 @NotBlank @Size(max = 300) String query, @Positive Long categoryId,
                 Boolean availableOnly, Boolean refinement, BookRecommendations.Mode mode) {}
    record Summary(UUID id, String title, int latestTurn, Instant updatedAt) {}
    record Detail(Summary conversation, List<Turn> turns, boolean hasOlder, List<String> directions) {}
    record Reply(Summary conversation, Turn turn, List<String> directions) {}
    record DirectionMenu(String context, List<String> directions, java.util.Map<String, Long> representatives) {}
    record Turn(int number, String question, String answer, Long categoryId, boolean availableOnly, boolean refinement,
                BookRecommendations.MatchMode matchMode, BookRecommendations.Mode mode, List<Card> books) {}
    record Card(long bookId, String title, String author, String coverPath, Integer stockAvailable,
                boolean archived, String direction, String reason,
                BookRecommendations.EvidenceField evidenceField, String evidenceExcerpt) {}
}
