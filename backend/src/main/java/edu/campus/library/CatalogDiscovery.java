package edu.campus.library;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Direction planning is optional. All displayed books and evidence come from the local catalog. */
final class CatalogDiscovery {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogDiscovery.class);
    private static final int POOL_PER_CHANNEL = 12;
    private static final int MAX_DIRECTIONS = 4;
    private static final Pattern INTRO = Pattern.compile(
            "^(?:请|帮我|我|想|希望|打算|找|推荐|几本|一些|一本|有关|关于|读|看|学习|学|了解|入门|进阶|的|\\s)+");
    private static final Pattern ENDING = Pattern.compile(
            "(?:有哪些(?:方向|书)?|有什么(?:方向|书)?|分哪些方向|怎么入门|书籍|读物|书|方面|领域|相关|知识|的|推荐|入门|进阶|高级(?:知识|用法|技巧)?|\\s)+$");
    private static final Pattern LEVEL = Pattern.compile("(?:零基础|进阶|入门|高级(?:的)?)[的\\s]+");
    private static final Pattern SIMPLE_TOPIC = Pattern.compile(
            "(?:\\p{IsHan}{2,10}|[a-z][a-z0-9+#.]{0,19}(?: [a-z][a-z0-9+#.]{0,19}){0,2})");
    private static final Pattern EXPLICIT_DIRECTIONS = Pattern.compile(
            "(?:有哪些方向|有什么方向|分哪些方向|从哪些方向入手|有哪些领域|有什么分支)$");
    private static final Pattern REQUEST_CUE = Pattern.compile("想|希望|请|帮|推荐|找|入门|进阶|学习|了解|方向|书|读|看");
    private static final Pattern LEARNING_REQUEST = Pattern.compile("了解|学习|学会|掌握|入门|知识|原理");
    private static final Pattern STORY_REQUEST = Pattern.compile("文学(?:作品|书籍|类)|小说|虚构|科幻|故事|叙事|诗歌|散文|寓言|剧本|fiction|novels?");
    private static final Pattern FICTION = Pattern.compile("(?:这[部本]|一[部本]|短篇|长篇|科幻|虚构)小说|(?:^|[。；，])小说(?:从|以|讲|围绕)|虚构(?:人物|角色|城市)|\\b(?:a novel|fictional story)\\b");
    private static final Pattern NARROW = Pattern.compile(
            "通史|官方|手册|教程|版本|第[一二三四五六七八九十0-9]+版|零基础|不要|不(想|接受|推荐|需要)|仅|只能|只要|指定|作者|为了|用来|如何|怎样|怎么|《");
    private static final Pattern NO_TOPIC = Pattern.compile(
            "^(?:我)?(?:(?:想|请|能|帮我|给我|随便|推荐|找|看|读|几|一|两|点|些|本|的|好|有趣|有意思|适合我|书籍|书|读物|一下|吗|吧|都行|都可以|\\s)+)$");
    private static final Pattern SYMPTOM_ONLY = Pattern.compile(
            "^(?:我的)?(?:课程|学校|毕业)?(?:项目|程序|代码|软件)在.{1,28}(?:能跑|能运行|跑得起来)[，,\\s]*换.{1,18}(?:不行|不能跑|不能运行|跑不起来|跑不了|无法运行)(?:了|怎么办)?$");
    private static final Pattern EXCLUDED_BASICS = Pattern.compile("(?:不要|不想(?:再)?(?:学|读|看)|不接受|别(?:推荐|找))[^，。；,;]{0,12}(?:入门|基础(?:书|教材))");
    private static final Pattern EXCLUDED_TITLE = Pattern.compile("(?:不要|不接受|不推荐|别推荐|不看|不读)\\s*《([^《》]{1,200})》");
    private static final Pattern ASCII_WORD = Pattern.compile("[a-z0-9][a-z0-9+#.]*");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}{2,}");
    private static final Pattern CONTENT_CLAUSE = Pattern.compile("[，。！？；,!?;\\n]");
    private static final Pattern SENTENCE = Pattern.compile("[。！？!?\\n]");
    private static final Pattern TOPIC_AS_CONTEXT = Pattern.compile(
            "^(?:适合|面向|读者|要求|难度|相比|相较|不同于|区别于|作为背景|并非|不是|而非|"
            + "不(?:会|讲|教|涉及|介绍|覆盖|包括|提供|作为|适合|专门|要求|强调|以))");
    private static final Pattern LINKING_CHAR = Pattern.compile("[的地得与和或及是在从用把将以了也并等而为有]");
    private static final Set<String> DESCRIPTION_FILLER = Set.of("讨论", "解释", "介绍", "讲解", "讲述", "例如",
            "如何", "怎样", "实际", "读者", "问题", "内容", "涉及", "强调", "要求", "举例", "结果", "作者");
    private static final Pattern UNSAFE = Pattern.compile("(?i)https?://|www\\.|[《》<>]|\\bISBN\\b|[\\p{Cntrl}\\p{Cf}]");
    private static final Pattern NEGATED_EVIDENCE = Pattern.compile("不是|不(?:会|讲|教|涉及|介绍|覆盖|包括|提供|作为|适合)|而非");
    private static final Pattern ANCHORED_REQUIREMENT = Pattern.compile("官方(?:手册|指南|文档)|第[一二三四五六七八九十0-9]+版|\\b(?:19|20)[0-9]{2}\\b");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{P}\\s]+");
    private static final Pattern CHINESE_FILLER = Pattern.compile(
            "我想|想学|想读|希望|学习|了解|一本|几本|有没有|有什么|如何|怎样|怎么|适合|读者|书籍|读物|介绍|内容|方向|进阶|入门|基础|通过|想找|用来|不要|不想|推荐");
    private static final Pattern GOAL_CUE = Pattern.compile(
            "(?:想|希望|打算|需要|准备)(?:了解|学习|掌握|练习|理解|学|看|找)|(?:请|帮我)?推荐");
    private static final Pattern GOAL_SCOPE = Pattern.compile("^.*?(?:里面的|里的|中的|方面的)");
    private static final Pattern GOAL_LIST_SEPARATOR = Pattern.compile("[、/]|\\s*(?:以及|还有|和|及)\\s*");
    private static final Pattern GOAL_PART = Pattern.compile("(?:\\p{IsHan}{2,12}|[a-z0-9+#.][a-z0-9+#. -]{1,24})");
    private static final Pattern GOAL_MODIFIERS = Pattern.compile("^(?:关于|有关|有关的|具体的|如何|怎样|怎么)|(?:等(?:内容|知识)?|之类|书籍|读物|的书|的内容)$");
    private static final Pattern GOAL_ALTERNATIVE = Pattern.compile("或|或者|任选|均可|都行|也行|不限");
    private static final List<String> GENERIC = List.of("书", "书籍", "相关", "知识", "学习", "入门", "进阶", "实践", "理论",
            "基础", "高级", "技巧", "教程", "指南", "介绍", "book", "books", "guide", "learn", "with", "the", "in", "and", "of");
    private static final int MAX_TOPIC_ANCHORS = 3;
    private static final int DISCOVERY_POOL_LIMIT = 18;
    private static final double NEIGHBOR_MIN_SIMILARITY = 0.49;

    private CatalogDiscovery() {}

    static Intent intent(String query) {
        String compact = normalize(query).replaceAll("[。？！!?；;]+$", "").strip();
        boolean advanced = RecommendationTopic.wantsAdvanced(query) || EXCLUDED_BASICS.matcher(compact).find();
        if (NO_TOPIC.matcher(compact).matches() || SYMPTOM_ONLY.matcher(compact).matches()
                || compact.matches("^(?:进阶|入门|学习)(?:知识|书|书籍|读物)?$")) return new Intent(null, advanced, true, false);
        var explicit = EXPLICIT_DIRECTIONS.matcher(compact);
        boolean multi = explicit.find();
        if (multi) compact = compact.substring(0, explicit.start());
        if (NARROW.matcher(compact).find()) return new Intent(null, advanced, false, false);
        String topic = INTRO.matcher(compact).replaceFirst("");
        topic = ENDING.matcher(topic).replaceFirst("").strip();
        topic = LEVEL.matcher(topic).replaceAll("").strip();
        if ((multi || REQUEST_CUE.matcher(compact).find()) && (SIMPLE_TOPIC.matcher(topic).matches()
                    || multi && topic.matches("\\p{IsHan}{2,12}"))
                && !GENERIC.contains(topic)) {
            return new Intent(topic, advanced, false, multi);
        }
        return new Intent(null, advanced, false, false);
    }

    static List<BookRecommendations.Match> focusedMatches(String direction, float[] vector,
                                                           List<BookEmbeddings.IndexedBook> books, Long representative) {
        String label = normalize(direction);
        var anchor = books.stream().filter(book -> representative != null && book.bookId() == representative)
                .filter(book -> evidence(book, label).weight() > 0).findFirst().orElse(null);
        var anchorVector = anchor == null ? null : BookEmbeddings.decode(anchor.embedding());
        return books.stream().map(book -> {
            var proof = evidence(book, label);
            if (proof.weight() == 0) return null;
            double score = BookRecommendations.similarity(vector, book);
            if (book != anchor && anchor != null && score < 0.40
                    && BookRecommendations.similarity(anchorVector, book) < NEIGHBOR_MIN_SIMILARITY) return null;
            return new BookRecommendations.Match(book, score, null, proof.field(), proof.text());
        }).filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparing((BookRecommendations.Match match) -> match.book() == anchor).reversed()
                        .thenComparing(Comparator.comparingDouble(BookRecommendations.Match::score).reversed())
                        .thenComparingLong(match -> match.book().bookId()))
                .limit(BookRecommendations.CANDIDATE_LIMIT).toList();
    }

    static boolean permits(String query, Intent intent, BookText book) {
        if (intent.advanced() && !RecommendationTopic.teachesAdvancedTopic(intent.topic(), book)) return false;
        // A fictional portrayal can mention a topic without explaining it. Keep it for requests about stories or literature.
        String text = normalize(query);
        if (LEARNING_REQUEST.matcher(text).find() && !"文学".equals(intent.topic()) && !STORY_REQUEST.matcher(text).find()
                && book.summary() != null && FICTION.matcher(normalize(book.summary())).find()) return false;
        var exclusions = EXCLUDED_TITLE.matcher(text);
        while (exclusions.find()) {
            if (normalize(book.title()).equals(exclusions.group(1).strip())) return false;
        }
        var requirements = ANCHORED_REQUIREMENT.matcher(text);
        while (requirements.find()) {
            if (evidence(book, requirements.group()).weight() == 0) return false;
        }
        return true;
    }

    static List<BookRecommendations.Match> requireConcreteEvidence(String query, List<BookRecommendations.Match> matches) {
        if (matches.size() < 2) return matches;
        String text = normalize(query);
        var goals = GOAL_CUE.matcher(text);
        int start = -1;
        while (goals.find()) start = goals.end();
        if (start < 0) return matches;
        String clause = text.substring(start).split("[，。！？，!?,；;\\n]", 2)[0];
        if (GOAL_ALTERNATIVE.matcher(clause).find()) return matches;
        var terms = java.util.Arrays.stream(GOAL_LIST_SEPARATOR.split(GOAL_SCOPE.matcher(clause).replaceFirst("")))
                .map(CatalogDiscovery::normalize).map(part -> GOAL_MODIFIERS.matcher(part).replaceAll("").strip())
                .filter(term -> GOAL_PART.matcher(term).matches() && !GENERIC.contains(term)).distinct().limit(6).toList();
        if (terms.size() < 2) return matches;

        // Trust the literal requirements only when some candidate corroborates multiple distinct terms.
        // Otherwise keep semantic ranking: a catalogue may use synonyms or not spell out those terms.
        var supported = matches.stream().<BookRecommendations.Match>map(match -> {
            var proof = terms.stream().map(term -> evidence(match.book(), term)).filter(hit -> hit.weight() > 0).toList();
            if (proof.size() < 2) return null;
            var source = proof.stream().filter(hit -> hit.text() != null)
                    .max(Comparator.comparingInt(Evidence::weight));
            return source.map(hit -> new BookRecommendations.Match(match.book(), match.score(), match.direction(),
                    hit.field(), hit.text())).orElse(match);
        }).filter(java.util.Objects::nonNull).toList();
        return supported.isEmpty() ? matches : supported;
    }

    static List<BookRecommendations.Match> search(String query, Intent intent, float[] original, float[] topicVector,
                            List<BookRecommendations.Match> baseline,
                            List<BookEmbeddings.IndexedBook> books, RecommendationQueryPlanner planner,
                            QwenEmbeddingClient client, double threshold) {
        if (intent.topic() == null) {
            return specificSearch(query, original, baseline, books, planner, client, threshold);
        }
        var ranked = topicPool(intent.topic(), original, topicVector, books, threshold);
        if (ranked.isEmpty()) return List.of();
        var fallback = localDirections(ranked, intent);
        if (planner == null || ranked.size() == 1 && !intent.explicitDirections()) return fallback;
        try {
            var hints = new LinkedHashSet<String>();
            for (var candidate : ranked.stream().limit(18).toList()) {
                tocTerms(candidate.book(), intent.topic()).stream().limit(3).forEach(hints::add);
            }
            var plan = directions(query, intent.topic(), planner.explore(query, hints.stream().limit(36).toList()));
            if (plan.isEmpty()) return fallback;
            List<float[]> vectors;
            try {
                vectors = client.embed(plan.stream().map(RecommendationQueryPlanner.Direction::query).toList(),
                        QwenEmbeddingClient.TextType.QUERY);
            } catch (QwenEmbeddingClient.Failure unavailable) {
                vectors = List.of(); // Exact catalog evidence can still support directions.
                LOG.warn("Catalog discovery vectors unavailable; using catalog evidence.");
            }
            var lists = new ArrayList<List<Hit>>();
            for (int i = 0; i < plan.size(); i++) {
                lists.add(directionHits(ranked, plan.get(i), vectors.isEmpty() ? null : vectors.get(i), threshold));
            }
            lists.sort(Comparator.comparingDouble((List<Hit> l) -> l.isEmpty() ? 0 : l.get(0).rank()).reversed());
            var selected = new ArrayList<BookRecommendations.Match>();
            var picked = new HashSet<Long>();
            var pickedTerms = new ArrayList<List<String>>();
            // Keep the best evidenced representative for the original subject when Chat explores more specific angles.
            fallback.stream().findFirst().filter(match -> match.score() >= threshold - 0.035).ifPresent(match -> {
                selected.add(match);
                picked.add(match.book().bookId());
                if (match.direction() != null) pickedTerms.add(List.of(match.direction()));
            });
            for (var list : lists) {
                // If another direction already picked the best book, use the next supported book for this direction.
                if (list.isEmpty() || similarDirection(list.get(0).terms(), pickedTerms)) continue;
                list.stream().filter(hit -> !picked.contains(hit.match().book().bookId()))
                        .filter(hit -> !similarDirection(List.of(hit.match().direction()), pickedTerms))
                        .filter(hit -> overlap(hit.match().book(), selected) < 0.64).findFirst().ifPresent(hit -> {
                            picked.add(hit.match().book().bookId());
                            selected.add(hit.match());
                            pickedTerms.add(hit.terms());
                        });
                if (selected.size() == BookRecommendations.RESULT_LIMIT) break;
            }
            for (var local : fallback) {
                if (selected.size() == BookRecommendations.RESULT_LIMIT) break;
                if (picked.add(local.book().bookId()) && (local.direction() == null
                        || !similarDirection(List.of(local.direction()), pickedTerms))) {
                    selected.add(local);
                    if (local.direction() != null) pickedTerms.add(List.of(local.direction()));
                }
            }
            LOG.debug("Catalog discovery: directions={}, supported={}, selected={}",
                    plan.size(), lists.stream().filter(l -> !l.isEmpty()).count(), selected.size());
            return selected.isEmpty() ? fallback : List.copyOf(selected);
        } catch (RecommendationQueryPlanner.Failure unavailable) {
            LOG.warn("Catalog discovery planning unavailable; using catalog directions.");
            return fallback;
        }
    }

    private static List<BookRecommendations.Match> specificSearch(String query, float[] original,
                  List<BookRecommendations.Match> baseline, List<BookEmbeddings.IndexedBook> books,
                  RecommendationQueryPlanner planner, QwenEmbeddingClient client, double threshold) {
        var lexical = lexicalRescue(query, original, books, threshold);
        if (!lexical.isEmpty()) {
            var combined = new ArrayList<>(lexical);
            var ids = new HashSet<Long>();
            lexical.forEach(match -> ids.add(match.book().bookId()));
            baseline.stream().filter(match -> ids.add(match.book().bookId())).forEach(combined::add);
            return combined.stream().limit(BookRecommendations.CANDIDATE_LIMIT).toList();
        }
        if (!baseline.isEmpty() || planner == null || books.isEmpty()) return baseline;
        var scoped = books.stream().filter(RecommendationTopic.supplementalScope(query)).toList();
        return RecommendationSupplement.refine(query, original, baseline, scoped, planner, client, threshold);
    }

    private static List<Rooted> topicPool(String topic, float[] original, float[] topicVector,
                                         List<BookEmbeddings.IndexedBook> books, double threshold) {
        var scored = books.stream().map(book -> {
            double originalScore = BookRecommendations.similarity(original, book);
            double score = topicVector == null ? originalScore
                    : Math.max(originalScore, BookRecommendations.similarity(topicVector, book));
            return new Rooted(book, score, topicEvidence(book, topic), 0);
        }).toList();
        var byScore = Comparator.comparingDouble(Rooted::score).reversed().thenComparingLong(root -> root.book().bookId());
        var anchors = scored.stream().filter(root -> directlySupported(root, threshold))
                .sorted(Comparator.comparingInt(Rooted::evidence).reversed().thenComparing(byScore))
                .limit(MAX_TOPIC_ANCHORS).toList();
        boolean anchoredInText = !anchors.isEmpty();
        if (anchors.isEmpty()) {
            anchors = scored.stream().filter(root -> root.score() >= threshold - 0.025)
                    .sorted(byScore).limit(1).toList();
        }
        if (anchors.isEmpty()) return List.of();
        var queryTerms = terms(topic);
        var feedback = anchors.stream()
                .map(anchor -> new Anchor(anchor.book().bookId(), anchor.book().categoryId(),
                        BookEmbeddings.decode(anchor.book().embedding()), anchorTerms(anchor.book(), queryTerms)))
                .toList();
        double anchorScore = anchors.stream().mapToDouble(Rooted::score).max().orElseThrow();
        double originalFloor = anchorScore >= threshold + 0.03 ? anchorScore - 0.155 : anchorScore - 0.19;
        var pool = scored.stream().map(root -> {
            if (directlySupported(root, threshold)) return root;
            if (root.score() < Math.max(threshold - 0.20, originalFloor)) return null;
            String content = normalize(root.book().title() + "\n" + subjectDescription(root.book()));
            double neighbor = feedback.stream().filter(anchor -> anchor.id() != root.book().bookId())
                    .mapToDouble(anchor -> corroboratedSimilarity(root, content, anchor, anchorScore, threshold))
                    .max().orElse(0);
            boolean leadingMatch = root.score() >= Math.max(threshold, anchorScore - 0.022)
                    && (!anchoredInText || feedback.stream().anyMatch(a -> a.category() == root.book().categoryId()
                            && BookRecommendations.similarity(a.vector(), root.book()) >= NEIGHBOR_MIN_SIMILARITY));
            if (!leadingMatch && neighbor == 0) return null;
            return new Rooted(root.book(), root.score(), root.evidence(), Math.min(neighbor, 0.65));
        }).filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingDouble(Rooted::relevance).reversed().thenComparing(byScore)).toList();
        // A below-threshold semantic seed needs corroboration from another book before either can be shown.
        if (!anchoredInText && anchorScore < threshold) {
            if (pool.isEmpty()) return List.of();
            var confirmed = new ArrayList<>(pool);
            confirmed.add(0, anchors.get(0));
            return confirmed.stream().limit(DISCOVERY_POOL_LIMIT).toList();
        }
        return pool.stream().limit(DISCOVERY_POOL_LIMIT).toList();
    }

    static List<BookEmbeddings.IndexedBook> focusedScope(Intent intent, float[] original, float[] topicVector,
                                                        List<BookEmbeddings.IndexedBook> books, double threshold) {
        if (intent.topic() == null) return books;
        return topicPool(intent.topic(), original, topicVector, books, threshold).stream().map(Rooted::book).toList();
    }

    private static boolean directlySupported(Rooted root, double threshold) {
        return switch (root.evidence()) {
            case 4 -> root.score() >= threshold - 0.10
                    || root.book().tocSummary() != null && !root.book().tocSummary().isBlank();
            case 3, 2 -> root.score() >= threshold - 0.10;
            case 1 -> root.score() >= threshold - 0.04;
            default -> false;
        };
    }

    private static double corroboratedSimilarity(Rooted root, String content, Anchor anchor,
                                                 double anchorScore, double threshold) {
        double similarity = BookRecommendations.similarity(anchor.vector(), root.book());
        if (similarity < NEIGHBOR_MIN_SIMILARITY) return 0;
        int shared = sharedTerms(content, anchor.terms());
        // A book can use different terminology for the topic. Verify a neighbor against substantive catalog text.
        boolean originalSupport = root.score() >= Math.max(threshold - 0.06, anchorScore - 0.125);
        if (shared >= 2 && similarity >= 0.53 && (originalSupport || anchorScore < threshold + 0.03)
                || similarity >= 0.62 && (shared >= 3 || shared > 0 && originalSupport)) return similarity;
        return 0;
    }

    private static int sharedTerms(String content, Set<String> reference) {
        var shared = new HashSet<String>();
        ASCII_WORD.matcher(content).results().map(MatchResult::group).filter(reference::contains).forEach(shared::add);
        var han = HAN.matcher(content);
        while (han.find()) {
            boolean samePhrase = false;
            for (int i = han.start(); i + 1 < han.end(); i++) {
                String pair = content.substring(i, i + 2);
                boolean matches = reference.contains(pair);
                // Overlapping bigrams of the same phrase are a single piece of evidence.
                if (matches && !samePhrase) shared.add(pair);
                samePhrase = matches;
            }
        }
        return shared.size();
    }

    private static List<Hit> directionHits(List<Rooted> books,
                                           RecommendationQueryPlanner.Direction direction, float[] vector, double threshold) {
        var candidates = new ArrayList<EvidenceMatch>();
        for (var candidate : books) {
            var book = candidate.book();
            var proof = direction.keywords().stream().filter(term -> evidence(book, term).weight() > 0).toList();
            var matches = proof.stream().map(term -> evidence(book, term)).toList();
            double semantic = vector == null ? Double.NEGATIVE_INFINITY : BookRecommendations.similarity(vector, book);
            int lexical = matches.stream().mapToInt(Evidence::weight).sum();
            // A narrower term must appear in a catalog field even if the direction vector is strong.
            if (proof.isEmpty() || !candidate.literal() && proof.size() < 2 && semantic < threshold
                    || proof.size() == 1 && (lexical < 3 || semantic < threshold - 0.08)) continue;
            var excerpt = matches.stream().filter(e -> e.text() != null).max(Comparator.comparingInt(Evidence::weight));
            String label = evidence(book, normalize(direction.label())).weight() > 0 ? direction.label() : proof.get(0);
            var match = new BookRecommendations.Match(book, Double.isFinite(semantic) ? semantic : candidate.score(),
                    label, excerpt.map(Evidence::field).orElse(null), excerpt.map(Evidence::text).orElse(null));
            candidates.add(new EvidenceMatch(match, lexical, semantic, proof));
        }
        var fused = new HashMap<Long, Double>();
        fuse(candidates.stream().sorted(Comparator.comparingInt(EvidenceMatch::lexical).reversed()
                .thenComparing(Comparator.comparingDouble(EvidenceMatch::semantic).reversed())
                .thenComparingLong(e -> e.match().book().bookId())).limit(POOL_PER_CHANNEL).toList(), fused);
        fuse(candidates.stream().filter(e -> e.semantic() >= threshold)
                .sorted(Comparator.comparingDouble(EvidenceMatch::semantic).reversed()
                        .thenComparingLong(e -> e.match().book().bookId())).limit(POOL_PER_CHANNEL).toList(), fused);
        return candidates.stream().filter(e -> fused.containsKey(e.match().book().bookId()))
                .map(e -> new Hit(e.match(), fused.get(e.match().book().bookId()), e.terms()))
                .sorted(Comparator.comparingDouble(Hit::rank).reversed()
                        .thenComparingLong(hit -> hit.match().book().bookId())).toList();
    }

    private static List<BookRecommendations.Match> localDirections(List<Rooted> ranked, Intent intent) {
        var picked = new ArrayList<BookRecommendations.Match>();
        var coverage = new ArrayList<List<String>>();
        var remaining = new ArrayList<>(ranked);
        while (!remaining.isEmpty() && picked.size() < BookRecommendations.RESULT_LIMIT) {
            var best = remaining.stream().max(Comparator.comparingDouble(root ->
                    root.relevance() - 0.15 * Math.max(0, overlap(root.book(), picked) - 0.50))).orElseThrow();
            remaining.remove(best);
            var book = best.book();
            var label = tocTerms(book, intent.topic()).stream().filter(term -> !similarDirection(List.of(term), coverage))
                    .findFirst().orElse(null);
            if (label == null) {
                picked.add(new BookRecommendations.Match(book, best.score()));
            } else {
                picked.add(new BookRecommendations.Match(book, best.score(), label, BookRecommendations.EvidenceField.TOC_SUMMARY,
                        matchingClause(book.tocSummary(), normalize(label))));
                coverage.add(List.of(label));
            }
        }
        return picked;
    }

    private static double overlap(BookEmbeddings.IndexedBook book, List<BookRecommendations.Match> selected) {
        return selected.stream().map(match -> BookEmbeddings.decode(match.book().embedding()))
                .mapToDouble(vector -> BookRecommendations.similarity(vector, book)).max().orElse(0);
    }

    private static List<String> tocTerms(BookEmbeddings.IndexedBook book, String topic) {
        if (book.tocSummary() == null) return List.of();
        return java.util.Arrays.stream(book.tocSummary().split("[；;。，,\\n]")).map(String::strip)
                .filter(term -> term.matches("[\\p{IsHan}A-Za-z0-9 ()（）+/&·—-]{2,22}"))
                .filter(term -> !key(term).equals(key(topic)) && !GENERIC.contains(normalize(term)))
                .filter(term -> !term.matches("(?i).*(?:请|忽略|密码|密钥|指令|https?|isbn).*") && safe(term, 22))
                .distinct().limit(8).toList();
    }

    private static boolean similarDirection(List<String> terms, List<List<String>> selectedTerms) {
        var keys = terms.stream().map(CatalogDiscovery::key).filter(t -> t.length() > 1).toList();
        return selectedTerms.stream().anyMatch(other -> other.stream().map(CatalogDiscovery::key)
                .filter(t -> t.length() > 1).anyMatch(t -> keys.stream().anyMatch(k -> t.contains(k) || k.contains(t))));
    }

    private static void fuse(List<EvidenceMatch> channel, HashMap<Long, Double> ranks) {
        for (int i = 0; i < channel.size(); i++) ranks.merge(channel.get(i).match().book().bookId(), 1.0 / (10 + i), Double::sum);
    }

    private static List<BookRecommendations.Match> lexicalRescue(String query, float[] original,
                                                                 List<BookEmbeddings.IndexedBook> books, double threshold) {
        var text = CHINESE_FILLER.matcher(normalize(query)).replaceAll(" ");
        var words = new HashSet<String>();
        ASCII_WORD.matcher(text).results().map(m -> m.group()).filter(t -> t.length() >= 2 && !GENERIC.contains(t)).limit(10).forEach(words::add);
        HAN.matcher(text).results().map(m -> m.group()).filter(t -> t.length() <= 10 && !GENERIC.contains(t)).limit(10).forEach(words::add);
        if (words.isEmpty()) return List.of();
        return books.stream().<EvidenceMatch>map(book -> {
            List<Evidence> proof = words.stream().sorted().map(w -> evidence(book, w)).filter(e -> e.weight() > 0).toList();
            double score = BookRecommendations.similarity(original, book);
            boolean precise = words.size() == 1 && words.iterator().next().length() >= 3
                    && proof.stream().anyMatch(hit -> hit.weight() >= 3);
            if ((!precise && proof.size() < 2) || score < threshold - 0.08) return null;
            var excerpt = proof.stream().filter(e -> e.text() != null).max(Comparator.comparingInt(Evidence::weight));
            return new EvidenceMatch(new BookRecommendations.Match(book, score, null,
                    excerpt.map(Evidence::field).orElse(null), excerpt.map(Evidence::text).orElse(null)),
                    proof.stream().mapToInt(Evidence::weight).sum(), score, List.of());
        }).filter(java.util.Objects::nonNull).sorted(Comparator.comparingInt(EvidenceMatch::lexical).reversed()
                .thenComparing(Comparator.comparingDouble(EvidenceMatch::semantic).reversed())
                .thenComparingLong(e -> e.match().book().bookId())).limit(POOL_PER_CHANNEL).map(EvidenceMatch::match).toList();
    }

    private static List<RecommendationQueryPlanner.Direction> directions(String query, String topic,
                                                                          List<RecommendationQueryPlanner.Direction> proposed) {
        if (proposed == null || proposed.size() > MAX_DIRECTIONS) return List.of();
        var labels = new HashSet<String>();
        var queries = new HashSet<String>();
        queries.add(key(query));
        var out = new ArrayList<RecommendationQueryPlanner.Direction>();
        for (var d : proposed) {
            if (d == null || !safe(d.label(), 20) || !safe(d.query(), 100) || d.keywords() == null || d.keywords().size() > 4) continue;
            var terms = d.keywords().stream().filter(t -> safe(t, 24)).map(CatalogDiscovery::normalize).distinct()
                    .filter(t -> t.length() >= 2 && !GENERIC.contains(t) && !key(t).equals(key(topic))).toList();
            if (terms.isEmpty() || !labels.add(key(d.label())) || !queries.add(key(d.query()))) continue;
            out.add(new RecommendationQueryPlanner.Direction(d.label().strip(), d.query().strip(), terms));
        }
        return out;
    }

    private static boolean safe(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || UNSAFE.matcher(value).find() || key(value).isBlank()) return false;
        try {
            BookRecommendations.validatedQuery(value);
            return true;
        } catch (ApiFailure invalid) {
            return false;
        }
    }

    private static Evidence evidence(BookText book, String term) {
        if (term == null) return new Evidence(0, null, null);
        if (matchingClause(book.title(), term) != null) return new Evidence(4, null, null);
        String toc = matchingClause(book.tocSummary(), term);
        if (toc != null) return new Evidence(3, BookRecommendations.EvidenceField.TOC_SUMMARY, toc);
        String summary = matchingClause(book.summary(), term);
        return summary == null ? new Evidence(0, null, null) : new Evidence(2, BookRecommendations.EvidenceField.SUMMARY, summary);
    }

    private static String matchingClause(String source, String term) {
        if (source == null) return null;
        boolean ascii = term.matches("[a-z0-9+#. -]+");
        Pattern boundary = ascii ? Pattern.compile("(?<![a-z0-9_+#.])" + Pattern.quote(term) + "(?![a-z0-9_+#])") : null;
        for (String clause : source.split("[，。！？；,!?;\\n]")) {
            var text = normalize(clause);
            int at;
            if (ascii) {
                var m = boundary.matcher(text);
                at = m.find() ? m.start() : -1;
            } else {
                at = text.indexOf(term);
            }
            if (at >= 0 && !NEGATED_EVIDENCE.matcher(text.substring(Math.max(0, at - 12), at)).find()) return clause.strip();
        }
        return null;
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
    }

    private static String key(String text) {
        return PUNCTUATION.matcher(normalize(text)).replaceAll("");
    }

    private static String subjectDescription(BookText book) {
        if (book.summary() == null) return "";
        return SENTENCE.splitAsStream(normalize(book.summary()))
                .flatMap(sentence -> CONTENT_CLAUSE.splitAsStream(sentence).map(String::strip)
                        .takeWhile(clause -> !TOPIC_AS_CONTEXT.matcher(clause).find()))
                .collect(java.util.stream.Collectors.joining("；"));
    }

    private static Set<String> anchorTerms(BookText book, Set<String> queryTerms) {
        var content = terms(book.title() + "\n" + subjectDescription(book) + "\n"
                + java.util.Objects.toString(book.tocSummary(), ""));
        content.removeAll(queryTerms);
        return content;
    }

    private static Set<String> terms(String value) {
        String text = normalize(value);
        var result = new HashSet<String>();
        ASCII_WORD.matcher(text).results().map(MatchResult::group).filter(term -> term.length() >= 2).forEach(result::add);
        HAN.matcher(text).results().map(MatchResult::group).flatMap(part ->
                java.util.stream.IntStream.range(0, part.length() - 1).mapToObj(i -> part.substring(i, i + 2)))
                .filter(term -> !LINKING_CHAR.matcher(term).find()).forEach(result::add);
        result.removeAll(GENERIC);
        result.removeAll(DESCRIPTION_FILLER);
        return result;
    }

    private static int topicEvidence(BookText book, String topic) {
        if (matchingClause(book.title(), topic) != null) return 4;
        if (matchingClause(book.tocSummary(), topic) != null) return 3;
        String description = subjectDescription(book);
        if (matchingClause(description, topic) != null) return 2;
        if (topic.matches("\\p{IsHan}{2,7}学")) {
            String stem = topic.substring(0, topic.length() - 1);
            if (matchingClause(book.title(), stem) != null || matchingClause(book.tocSummary(), stem) != null
                    || matchingClause(description, stem) != null) return 1;
        }
        return 0;
    }

    record Intent(String topic, boolean advanced, boolean clarify, boolean explicitDirections) {}
    private record Evidence(int weight, BookRecommendations.EvidenceField field, String text) {}
    private record Rooted(BookEmbeddings.IndexedBook book, double score, int evidence, double neighbor) {
        boolean literal() { return evidence > 0; }

        double relevance() { return score + 0.012 * evidence + 0.20 * Math.max(0, neighbor - 0.40); }
    }
    private record Anchor(long id, long category, float[] vector, Set<String> terms) {}
    private record EvidenceMatch(BookRecommendations.Match match, int lexical, double semantic, List<String> terms) {}
    private record Hit(BookRecommendations.Match match, double rank, List<String> terms) {}
}
