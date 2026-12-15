package edu.campus.library;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class RecommendationTopic {
    private static final String LANGUAGE = "(?<![a-z0-9_+#.])(?:python|javascript|typescript|java|c)(?![a-z0-9_+#])";
    private static final Pattern LANGUAGE_NAME = Pattern.compile(LANGUAGE);
    private static final String ZERO_BACKGROUND = "零基础|从零开始|(?:还)?没(?:有)?学过|从没(?:有)?学过";
    private static final String START_LEARNING = "\\s*(?:[，,]\\s*)?(?:(?:想|要|开始|打算)\\s*)?(?:学(?:习)?\\s*)?";
    private static final Pattern LANGUAGE_ZERO = Pattern.compile(
            "(?:" + ZERO_BACKGROUND + ")" + START_LEARNING + LANGUAGE
                    + "|" + LANGUAGE + "\\s*(?:(?:编程|语言)\\s*)?(?:的\\s*)?(?:零基础|从零开始)");
    private static final Pattern LANGUAGE_BEGINNER = Pattern.compile(
            LANGUAGE + "\\s*(?:(?:编程|语言)\\s*)?(?:的\\s*)?(?:入门|基础|零基础|初学|从零开始)"
                    + "|(?:初学|入门|刚开始学(?:习)?)" + START_LEARNING + LANGUAGE
                    + "|" + LANGUAGE + "\\s*(?:语言\\s*)?(?:怎么|如何)\\s*入门"
                    + "|基础\\s*(?:的\\s*)?" + LANGUAGE
                    + "(?=\\s*(?:(?:编程|语言)?(?:知识|入门|教程)|语法|[，。；！？,;!?]|$))");
    private static final Pattern BACKGROUND_PREFIX = Pattern.compile(
            "(?:已经|已|早就)?\\s*(?:掌握了?|学过|学完|学会了?|熟悉|具备|有(?:一些|一定|一点)?|懂|会(?:写)?)\\s*(?:一些|一点|一定的)?\\s*$");
    private static final Pattern ADVANCED_GOAL = Pattern.compile(
            "进阶|提高篇|高级(?:用法|知识|技巧|特性|专题|应用|编程|实践|课程|教程)");
    private static final Pattern BEGINNER_TITLE = Pattern.compile(
            "入门|零基础|初学者|基础知识|基础教程|从零开始"
                    + "|\\b(?:for beginners|fundamentals|start here|getting started|from scratch|head first)\\b");
    private static final Pattern ADVANCED_MATERIAL = Pattern.compile(
            ADVANCED_GOAL.pattern() + "|深入理解|深度实践|从入门到精通|\\b(?:advanced|in depth|deep dive)\\b");
    private static final Pattern INTRODUCTORY_DESCRIPTION = Pattern.compile(
            "(?:刚|初次|新近)接触|(?:面向|适合)[^，。；！？,;!?]{0,16}(?:新手|初学者|初学|零基础)"
                    + "|(?:第一次|首次)\\s*(?:接触|学习|使用)|(?:从零|由零)开始|从(?:最基本|基础语法)学起");
    private static final Pattern TOPIC_PREREQUISITE = Pattern.compile("^\\s*(?:适合|面向|要求|需要|(?:专)?为)\\s*");
    private static final Pattern TOOL_PREFIX = Pattern.compile("(?:使用|用|采用|基于|通过|借助|用到)\\s*$");
    private static final Pattern EXPERIENCED_AUDIENCE = Pattern.compile(
            "(?:适合|面向|要求|需要|(?:专)?为)\\s*(?:已(?:经)?)?\\s*"
                    + "(?:(?:会写|会用|写过|掌握|熟悉|具备|有过)[^，。；！？,;!?]{1,32}"
                    + "|(?:有|学过)[^，。；！？,;!?]{1,24}(?:基础|经验))");
    private static final Pattern CHINA_SURVEY = Pattern.compile(
            "中国(?:古代|历代)?(?:的)?(?:通史|全史|简史|历史(?:概览|概论|总览|导论|入门))");
    private static final Pattern ALTERNATIVE = Pattern.compile("或者|或是|都行|也行|也可以|替代|类似|相似|不限|不一定");
    private static final Pattern NEGATED = Pattern.compile(
            "不(?:是|属于|讲|教|讨论|介绍|覆盖|涉及|包括|提供|需要|要求|想|要|读|看|找|学|推荐|打算|接受)|别(?:推荐|找)|除了|而非|非$");
    private static final Pattern REQUIRES_EXPERIENCE = Pattern.compile(
            "(?:适合|面向|要求|需要|需)\\s*(?:已经|已|先)?\\s*"
                    + "(?:会|熟悉|掌握|具备|有|(?:学习过|学过)(?!\\s*(?:一些|一点|少量)))"
                    + "[^，。；！？,;!?]{0,24}(?:编程|" + LANGUAGE + "|语法|基础|经验)");
    private static final Pattern EXCLUDES_BEGINNERS = Pattern.compile(
            "不适合(?:完全)?(?:零基础|初学者)|不是(?:面向)?(?:零基础|语法入门)|不以零基础语法为主");
    private static final List<Pattern> FOUNDATION_CHAPTERS = List.of(
            Pattern.compile("变量|(?:数据)?类型与(?:运算符|表达式)|基本类型"),
            Pattern.compile("控制流|流程控制|循环|条件语句"),
            Pattern.compile("函数与|函数\\s*$|定义函数|类和对象|对象与类"));

    private RecommendationTopic() {}

    static Predicate<BookText> evidenceFor(String query) {
        String text = normalize(query);
        if (hasEvidence(ALTERNATIVE, text)) return book -> true;
        var languages = LANGUAGE_NAME.matcher(text).results().map(match -> match.group()).distinct().toList();
        boolean chinaSurvey = hasEvidence(CHINA_SURVEY, text);
        if (languages.size() == 1 && !chinaSurvey) {
            boolean fromZero = hasBeginnerGoal(LANGUAGE_ZERO, text);
            if (fromZero || hasBeginnerGoal(LANGUAGE_BEGINNER, text)) {
                return languageEvidence(languages.get(0), fromZero);
            }
        }
        if (languages.isEmpty() && chinaSurvey) {
            return book -> catalogEvidence(CHINA_SURVEY, book);
        }
        return book -> true;
    }

    static boolean wantsAdvanced(String query) {
        String text = normalize(query);
        return !hasEvidence(ALTERNATIVE, text) && hasEvidence(ADVANCED_GOAL, text);
    }

    static boolean hasAdvancedEvidence(BookText book) {
        String title = normalize(book.title());
        String summary = normalize(book.summary());
        String toc = normalize(book.tocSummary());
        if (hasEvidence(ADVANCED_MATERIAL, title)) return true;
        if (hasEvidence(BEGINNER_TITLE, title) || hasEvidence(INTRODUCTORY_DESCRIPTION, summary)) return false;
        if (hasEvidence(ADVANCED_MATERIAL, toc) || hasEvidence(ADVANCED_MATERIAL, summary)) return true;
        // Audience is a prerequisite. Also require some evidence about what the book actually teaches.
        return hasEvidence(EXPERIENCED_AUDIENCE, summary)
                && (!toc.isBlank() || java.util.Arrays.stream(summary.split("[，。；！？,;!?\\n]"))
                    .anyMatch(part -> !part.isBlank() && !TOPIC_PREREQUISITE.matcher(part).find()));
    }

    static boolean teachesAdvancedTopic(String topic, BookText book) {
        if (!hasAdvancedEvidence(book)) return false;
        if (topic == null || !LANGUAGE_NAME.matcher(topic).matches()) return true;
        var term = Pattern.compile("(?<![a-z0-9_+#.])" + topic + "(?![a-z0-9_+#])");
        if (hasEvidence(term, normalize(book.title())) || hasEvidence(term, normalize(book.tocSummary()))) return true;
        // A language can be a prerequisite or example implementation for a book whose main subject is different.
        for (String clause : normalize(book.summary()).split("[，。；！？,;!?\\n]")) {
            if (TOPIC_PREREQUISITE.matcher(clause).find()) continue;
            var occurrences = term.matcher(clause);
            while (occurrences.find()) {
                String prefix = clausePrefix(clause, occurrences.start());
                if (!BACKGROUND_PREFIX.matcher(prefix).find() && !TOOL_PREFIX.matcher(prefix).find()
                        && !negated(clause, occurrences.start())) return true;
            }
        }
        return false;
    }

    static Predicate<BookText> supplementalScope(String query) {
        String text = normalize(query);
        if (hasEvidence(ALTERNATIVE, text) || text.contains("《")) return book -> true;
        var languages = LANGUAGE_NAME.matcher(text).results().filter(match -> {
            String prefix = clausePrefix(text, match.start());
            return !BACKGROUND_PREFIX.matcher(prefix).find() && !negated(text, match.start());
        }).map(match -> match.group()).distinct().toList();
        if (languages.size() != 1) return book -> true;
        var term = Pattern.compile("(?<![a-z0-9_+#.])" + languages.get(0) + "(?![a-z0-9_+#])");
        return book -> catalogEvidence(term, book);
    }

    private static boolean hasBeginnerGoal(Pattern pattern, String text) {
        // Do not turn prior knowledge ("已经掌握 Java 基础") into a search requirement.
        var matches = pattern.matcher(text);
        while (matches.find()) {
            String prefix = clausePrefix(text, matches.start());
            if (!BACKGROUND_PREFIX.matcher(prefix).find() && !TOOL_PREFIX.matcher(prefix).find()
                    && !negated(text, matches.start())) return true;
        }
        return false;
    }

    private static Predicate<BookText> languageEvidence(String language, boolean fromZero) {
        String term = "(?<![a-z0-9_+#.])" + language + "(?![a-z0-9_+#])";
        var titleLanguage = Pattern.compile(term);
        var instruction = Pattern.compile(term + "\\s*(?:(?:编程|语言)\\s*)?(?:的\\s*)?[：:\\s]*"
                + "(?:从(?:零|入门)|零基础|初学|入门|(?:编程|语言|语法)?基础|基本语法|语法)"
                + "|(?:零基础|从零开始|入门)\\s*(?:学(?:习)?)?\\s*" + term);
        var priorStudy = Pattern.compile("(?:适合|面向|要求|需要|需)\\s*(?:已(?:经)?)?\\s*(?:学过|写过)"
                + "\\s*(?:(?:一些|一点)\\s*)?" + term);
        return book -> {
            String summary = normalize(book.summary());
            if (EXCLUDES_BEGINNERS.matcher(summary).find() || hasEvidence(REQUIRES_EXPERIENCE, summary)
                    || fromZero && (hasEvidence(priorStudy, summary) || hasEvidence(EXPERIENCED_AUDIENCE, summary)
                            && hasEvidence(titleLanguage, summary))) return false;
            String title = normalize(book.title());
            String toc = normalize(book.tocSummary());
            if (hasEvidence(instruction, title) || hasEvidence(instruction, toc)) {
                return true;
            }
            // A description of what the reader already knows cannot be used as evidence of what the book teaches.
            for (String clause : summary.split("[，。；！？,;!?\\n]")) {
                if (!EXPERIENCED_AUDIENCE.matcher(clause.stripLeading()).lookingAt()
                        && hasEvidence(instruction, clause)) return true;
            }
            // Foundations can be evident in a language textbook's chapters even without the word "beginner".
            return hasEvidence(titleLanguage, title)
                    && FOUNDATION_CHAPTERS.stream().filter(chapter -> hasEvidence(chapter, toc)).count() >= 2;
        };
    }

    private static boolean catalogEvidence(Pattern pattern, BookText book) {
        return hasEvidence(pattern, normalize(book.title())) || hasEvidence(pattern, normalize(book.tocSummary()))
                || hasEvidence(pattern, normalize(book.summary()));
    }

    private static boolean hasEvidence(Pattern pattern, String text) {
        for (String clause : text.split("[，。；！？、,;!?\\n]")) {
            var occurrences = pattern.matcher(clause);
            while (occurrences.find()) {
                if (!negated(clause, occurrences.start())) return true;
            }
        }
        return false;
    }

    private static boolean negated(String text, int start) {
        return NEGATED.matcher(clausePrefix(text, start)).find();
    }

    private static String clausePrefix(String text, int start) {
        int clause = start;
        while (clause > 0 && start - clause < 18 && "，。；！？、,;!?\n".indexOf(text.charAt(clause - 1)) < 0) clause--;
        return text.substring(clause, start);
    }

    private static String normalize(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
}
