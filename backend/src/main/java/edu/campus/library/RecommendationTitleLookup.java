package edu.campus.library;

import java.util.regex.Pattern;

final class RecommendationTitleLookup {
    private static final Pattern QUOTED_TITLE = Pattern.compile("《([^《》\\r\\n]{1,200})》");
    private static final Pattern CLAUSE = Pattern.compile("[，,。！!？?；;：:]");
    private static final Pattern LEADING_SEPARATOR = Pattern.compile("^[\\s，,。！!？?；;]+");
    private static final Pattern OPEN_ENDED = Pattern.compile(
            "类似|相似|同类|差不多|风格接近|(?:像|读过|看过|读完|看完|除了|不想读|不想看|不想借"
                    + "|不要(?:推荐)?|别推荐|不推荐|不接受|不找|不读|不看|不借)\\s*$");
    private static final Pattern LOOKUP_PREFIX = Pattern.compile(
            "(?:请\\s*)?(?:帮我\\s*)?(?:我?想\\s*)?(?:(?:找|查)(?:一下)?|查询|借|看|读)\\s*(?:一下|这本书)?");
    private static final Pattern CATALOG_PREFIX = Pattern.compile(
            "(?:请问\\s*)?(?:学校图书馆|图书馆|我们馆|你们馆|馆里|馆藏)?\\s*(?:有没有|是否有|有)\\s*");
    private static final Pattern EXCLUSIVE = Pattern.compile(
            "(?:只(?:想|能|允许)?(?:读|借|找|看|查)|只要|只接受|书名是)[^《》]{0,40}$");
    private static final Pattern IN_CATALOG = Pattern.compile(
            "^(?:(?:这本(?:书)?|在|学校|图书馆|我们馆|馆里|馆藏|你们馆)\\s*)*"
                    + "(?:有没有|有吗|有么|在吗|能借吗|借吗|可借吗|可以借吗|借得到吗|还有库存吗|是否在馆)"
                    + "(?=\\s*(?:$|[，,。！!？?；;]))");
    private static final Pattern SIMPLE_SUFFIX = Pattern.compile("^(?:这本(?:书)?|可以吗)[。！!？?]*$");
    private static final Pattern NOT_AN_ALTERNATIVE = Pattern.compile(
            "^(?:不要|不用|不接受|别推荐|不推荐|不可用)(?:推荐|给我)?\\s*(?:相似|类似|其他|别的|替代|《)");
    private static final Pattern EXCLUDED_TITLE = Pattern.compile(
            "(?:^|[，,。；;])\\s*(?:不接受|不要|别推荐|不推荐)\\s*$");
    private static final Pattern ACCEPTS_ALTERNATIVES = Pattern.compile(
            "(?:没有|找不到|借不到)\\s*(?:的话|也)?[，,\\s]*(?:可以|也可以|就|请|帮我|给我|推荐|找|换)"
                    + "|(?:^|[，,。；;])\\s*(?:也想找|顺便找|再找|也可以推荐)");

    private RecommendationTitleLookup() {}

    static String requestedTitle(String query) {
        var first = QUOTED_TITLE.matcher(query);
        if (!first.find()) return null;
        String title = first.group(1).strip();
        if (title.isEmpty()) return null;

        String prefix = query.substring(0, first.start()).strip();
        String suffix = query.substring(first.end()).strip();
        String[] clauses = CLAUSE.split(prefix, -1);
        String currentClause = clauses[clauses.length - 1].strip();
        if (OPEN_ENDED.matcher(currentClause).find() || ACCEPTS_ALTERNATIVES.matcher(suffix).find()) return null;

        String tail = LEADING_SEPARATOR.matcher(suffix).replaceFirst("");
        var otherTitle = QUOTED_TITLE.matcher(tail);
        while (otherTitle.find()) {
            if (!EXCLUDED_TITLE.matcher(tail.substring(0, otherTitle.start())).find()) return null;
        }

        boolean plainTitle = prefix.isEmpty() && tail.isEmpty();
        boolean directLookup = (LOOKUP_PREFIX.matcher(currentClause).matches() || EXCLUSIVE.matcher(currentClause).find())
                && (tail.isEmpty() || SIMPLE_SUFFIX.matcher(tail).matches()
                    || NOT_AN_ALTERNATIVE.matcher(tail).find());
        boolean catalogQuestion = CATALOG_PREFIX.matcher(currentClause).matches()
                && (tail.isEmpty() || tail.matches("^(?:这本(?:书)?)?(?:吗|么)?[。！!？?]*$"));
        return plainTitle || directLookup || catalogQuestion || IN_CATALOG.matcher(tail).find() ? title : null;
    }
}
