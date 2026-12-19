"""Regenerate the print figures used by docs/training (requires Pillow).

Run from the project root: python scripts/report/render_training_figures.py
For other systems, pass installed CJK and monospace fonts as arguments.
"""

from argparse import ArgumentParser
from math import atan2, cos, pi, sin
from pathlib import Path
from textwrap import dedent
from unicodedata import east_asian_width

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "docs" / "training" / "figures"
JAVA = ROOT / "backend" / "src" / "main" / "java" / "edu" / "campus" / "library"
WINDOWS_FONTS = Path("C:/Windows/Fonts")
SCALE = 1.5
INK, LABEL, RULE, PAPER = "#181818", "#303030", "#87909a", "white"


def px(value):
    return round(value * SCALE)


class Figure:
    def __init__(self, height, cjk, bold, mono):
        self.image = Image.new("RGB", (px(1200), px(height)), PAPER)
        self.draw = ImageDraw.Draw(self.image)
        self.cjk, self.bold, self.mono = cjk, bold, mono

    def font(self, path, size):
        return ImageFont.truetype(str(path), px(size))

    def text(self, x, y, value, size=21, color=INK, *, bold=False, anchor="mm"):
        self.draw.text((px(x), px(y)), value,
                       font=self.font(self.bold if bold else self.cjk, size),
                       fill=color, anchor=anchor)

    def line(self, points, color=INK, width=2):
        self.draw.line([(px(x), px(y)) for x, y in points], fill=color, width=px(width), joint="curve")

    def shape(self, rect, *, rounded=0):
        coords = tuple(map(px, rect))
        if rounded:
            self.draw.rounded_rectangle(coords, radius=px(rounded), fill=PAPER, outline=INK, width=px(2))
        else:
            self.draw.rectangle(coords, fill=PAPER, outline=INK, width=px(2))

    def node(self, rect, lines, *, process=False):
        self.shape(rect, rounded=18 if process else 0)
        left, top, right, bottom = rect
        x, y = (left + right) / 2, (top + bottom) / 2
        for i, line in enumerate(lines):
            self.text(x, y + (i - (len(lines) - 1) / 2) * 34, line, size=24, bold=process)

    def store(self, rect, number, label):
        left, top, right, bottom = rect
        self.line([(right, top), (left, top), (left, bottom), (right, bottom)])
        self.line([(left + 58, top), (left + 58, bottom)])
        self.text(left + 29, (top + bottom) / 2, number, size=22, bold=True)
        self.text((left + 58 + right) / 2, (top + bottom) / 2, label, size=21)

    def decision(self, x, y, half_width, half_height, label):
        points = [(x - half_width, y), (x, y - half_height), (x + half_width, y),
                  (x, y + half_height), (x - half_width, y)]
        self.line(points)
        self.text(x, y, label, size=23, bold=True)

    def arrow(self, points, label=None, at=None, *, anchor="mm"):
        self.line(points)
        (last_x, last_y), (end_x, end_y) = points[-2:]
        angle = atan2(end_y - last_y, end_x - last_x)
        tip = [(end_x, end_y)]
        for offset in (-pi / 6, pi / 6):
            tip.append((end_x - 13 * cos(angle + offset), end_y - 13 * sin(angle + offset)))
        self.draw.polygon([(px(x), px(y)) for x, y in tip], fill=INK)
        if label is not None:
            self.text(*at, label, size=20, color=LABEL, anchor=anchor)

    def save(self, filename):
        self.image.save(OUTPUT / filename, dpi=(300, 300), optimize=True)


def context(fonts):
    f = Figure(585, *fonts)
    f.node((454, 40, 746, 545), ["0  阅见", "校园图书馆平台"], process=True)
    for y, actor, incoming, outgoing in [
        (60, "学生", "查询／借还／荐书请求", "馆藏／借阅／推荐结果"),
        (253, "馆员", "书目资料／柜台操作", "库存／索引／办理结果"),
        (446, "超级管理员", "账号变更／审计查询", "账号／审计记录"),
    ]:
        f.node((32, y, 224, y + 86), [actor])
        f.arrow([(224, y + 31), (454, y + 31)], incoming, (339, y + 16))
        f.arrow([(454, y + 73), (224, y + 73)], outgoing, (339, y + 58))

    for y, service, outgoing, incoming in [
        (149, "云端向量服务", "待编码文本", "文本向量"),
        (351, "本地 Chat 服务", "问题／馆藏提示", "方向／候选选择"),
    ]:
        f.node((976, y, 1168, y + 86), [service])
        f.arrow([(746, y + 31), (976, y + 31)], outgoing, (861, y + 16))
        f.arrow([(976, y + 73), (746, y + 73)], incoming, (861, y + 58))
    f.save("system-context.png")


def loans(fonts):
    f = Figure(575, *fonts)
    f.node((36, 124, 225, 249), ["学生／馆员"])
    f.node((425, 124, 723, 249), ["1.1  校验身份与权限"], process=True)
    f.node((425, 412, 723, 537), ["1.2  核对借阅条件", "登记借还与更新库存"], process=True)
    f.store((933, 124, 1167, 190), "D1", "账号")
    f.store((933, 292, 1167, 392), "D2", "馆藏及库存")
    f.store((933, 433, 1167, 537), "D3", "借阅记录")
    f.arrow([(225, 165), (425, 165)], "借还请求", (325, 148))
    f.arrow([(425, 223), (225, 223)], "权限校验提示", (325, 206))
    f.arrow([(933, 164), (723, 164)], "账号角色及状态", (828, 147))
    f.arrow([(576, 249), (576, 412)], "已授权的借还请求", (597, 318), anchor="lm")
    f.arrow([(933, 315), (773, 315), (773, 433), (723, 433)],
            "在架状态／库存", (850, 298))
    f.arrow([(723, 455), (824, 455), (824, 372), (933, 372)],
            "更新库存", (875, 355))
    f.arrow([(933, 495), (723, 495)], "未还／逾期记录", (828, 480))
    f.arrow([(723, 530), (933, 530)], "新增／更新借阅记录", (828, 515))
    f.arrow([(425, 470), (130, 470), (130, 249)], "办理结果／借阅记录", (281, 453))
    f.save("loan-data-flow.png")


def recommendations(fonts):
    f = Figure(802, *fonts)
    f.node((35, 58, 206, 163), ["读者"])
    f.node((403, 58, 707, 163), ["2.1  解析荐书请求"], process=True)
    f.node((403, 345, 707, 474), ["2.2  检索与核验", "馆藏候选"], process=True)
    f.node((403, 665, 707, 764), ["2.3  保存并返回结果"], process=True)
    f.store((955, 58, 1169, 161), "D4", "会话与消息")
    f.node((955, 188, 1169, 283), ["云端向量服务"])
    f.store((955, 304, 1169, 368), "D2", "馆藏资料")
    f.store((955, 403, 1169, 473), "D5", "馆藏索引")
    f.node((955, 507, 1169, 605), ["本地 Chat 服务"])
    f.store((955, 665, 1169, 764), "D4", "会话与消息")
    f.arrow([(206, 108), (403, 108)], "问题及筛选条件", (304, 92))
    f.arrow([(955, 108), (707, 108)], "上一条有效需求", (832, 92))
    f.arrow([(553, 163), (553, 345)], "检索请求／补问状态", (568, 241), anchor="lm")
    f.arrow([(707, 357), (770, 357), (770, 213), (955, 213)], "查询／主题文本", (862, 197))
    f.arrow([(955, 261), (812, 261), (812, 383), (707, 383)], "查询向量", (883, 245))
    f.arrow([(955, 337), (916, 337), (916, 410), (707, 410)], "当前馆藏资料", (844, 395))
    f.arrow([(955, 438), (707, 438)], "有效向量", (831, 422))
    f.arrow([(707, 449), (797, 449), (797, 533), (955, 533)], "问题／馆藏提示", (875, 517))
    f.arrow([(955, 579), (772, 579), (772, 470), (707, 470)], "方向／候选选择", (863, 563))
    f.arrow([(553, 474), (553, 665)], "书目、证据或无匹配结果", (569, 615), anchor="lm")
    f.arrow([(707, 721), (955, 721)], "本轮问答与推荐记录", (831, 705))
    f.arrow([(403, 721), (119, 721), (119, 163)], "答复／推荐书目／方向", (260, 705))
    f.save("recommendation-data-flow.png")


def index_data_flow(fonts):
    f = Figure(728, *fonts)
    f.node((36, 64, 210, 154), ["馆员"])
    f.node((451, 64, 743, 154), ["3.1  读取待建书目", "定时选择或手动提交"], process=True)
    f.node((451, 289, 743, 393), ["3.2  组成书目文本", "并请求文档向量"], process=True)
    f.node((451, 575, 743, 677), ["3.3  核对资料版本", "并写入有效索引"], process=True)
    f.store((971, 64, 1170, 154), "D2", "馆藏资料")
    f.node((971, 289, 1170, 393), ["云端向量服务"])
    f.store((971, 418, 1170, 506), "D2", "馆藏资料")
    f.store((971, 575, 1170, 677), "D5", "馆藏索引")
    f.arrow([(210, 106), (451, 106)], "单本重建请求", (330, 89))
    f.arrow([(971, 106), (743, 106)], "在架书目／资料版本", (857, 89))
    f.arrow([(597, 154), (597, 289)], "题名、分类、简介、目录等", (616, 223), anchor="lm")
    f.arrow([(743, 325), (971, 325)], "馆藏文档文本", (857, 308))
    f.arrow([(971, 376), (743, 376)], "文档向量", (857, 359))
    f.arrow([(597, 393), (597, 575)], "向量、来源文本及原版本", (616, 523), anchor="lm")
    f.arrow([(971, 462), (938, 462), (938, 597), (743, 597)], "当前书目版本", (842, 580))
    f.arrow([(743, 655), (971, 655)], "有效文档向量与版本", (857, 638))
    f.arrow([(451, 625), (123, 625), (123, 154)], "索引状态／处理结果", (285, 608))
    f.save("index-data-flow.png")


def loan_workflow(fonts):
    f = Figure(642, *fonts)
    f.node((435, 24, 765, 92), ["接收借还请求"], process=True)
    f.decision(600, 175, 135, 48, "业务类型")
    f.arrow([(600, 92), (600, 127)])
    for x, operation, check, decision, success, other, positive, negative in [
        (300, "借出", ["校验学生、馆藏与借阅条件"], "允许借出？",
         ["写入借阅记录", "扣减可借册数"], ["返回失败原因"], "是", "否"),
        (900, "归还", ["核对借阅记录与操作权限"], "尚未归还？",
         ["写入归还信息", "回补可借册数"], ["返回原归还记录"], "是", "否"),
    ]:
        f.arrow([(x + (165 if x < 600 else -165), 175), (x, 175), (x, 247)],
                operation, (x + (84 if x < 600 else -84), 158))
        f.node((x - 220, 247, x + 220, 317), check, process=True)
        f.arrow([(x, 317), (x, 355)])
        f.decision(x, 408, 146, 53, decision)
        for offset, label, result in [(-144, positive, success), (144, negative, other)]:
            branch = x + offset
            f.arrow([(x + (92 if offset > 0 else -92), 428), (branch, 428), (branch, 528)],
                    label, (branch + (18 if offset > 0 else -18), 481))
            f.node((branch - 126, 528, branch + 126, 607), result, process=True)
    f.save("loan-workflow.png")


def entities(fonts):
    f = Figure(649, *fonts)
    for x, y, name, table in [
        (45, 45, "馆藏分类", "book_category"), (460, 45, "图书", "book"),
        (875, 45, "图书向量", "book_embedding"), (45, 273, "用户", "app_user"),
        (460, 273, "借阅记录", "loan"), (460, 501, "荐书会话", "recommendation_conversation"),
        (875, 501, "荐书消息", "recommendation_message"),
    ]:
        f.shape((x, y, x + 280, y + 92))
        f.text(x + 140, y + 28, name, size=25, bold=True)
        f.text(x + 140, y + 63, table, size=18)

    for x1, x2, y in [(325, 460, 91), (740, 875, 91), (325, 460, 319), (740, 875, 547)]:
        f.line([(x1, y), (x2, y)])
        f.text(x1 + 16, y - 16, "1", size=19)
        f.text(x2 - 27, y - 16, "0..n", size=19)
    f.line([(600, 137), (600, 273)])
    f.text(611, 158, "1", size=19, anchor="lm")
    f.text(611, 251, "0..n", size=19, anchor="lm")
    f.line([(185, 365), (185, 547), (460, 547)])
    f.text(196, 386, "1", size=19, anchor="lm")
    f.text(433, 531, "0..n", size=19)
    f.save("library-entities.png")


def search_workflow(fonts):
    f = Figure(722, *fonts)
    f.node((425, 25, 775, 89), ["接收问题及筛选条件"], process=True)
    f.arrow([(600, 89), (600, 124)])
    f.decision(600, 173, 190, 49, "是否指定了书名？")
    f.arrow([(410, 173), (200, 173), (200, 294)], "是", (302, 153))
    f.node((42, 294, 358, 380), ["查询同名在架馆藏", "返回同名书或空结果"], process=True)
    f.arrow([(600, 222), (600, 270)], "否", (625, 248))
    f.decision(600, 320, 190, 50, "需求是否足以检索？")
    f.arrow([(790, 320), (998, 320), (998, 420)], "否", (895, 299))
    f.node((842, 420, 1154, 507), ["提示补充主题", "或说明阅读目标"], process=True)
    f.arrow([(600, 370), (600, 413)], "是", (625, 391))
    f.node((415, 413, 785, 490), ["按所选模式召回馆藏候选"], process=True)
    f.arrow([(600, 490), (600, 523)])
    f.node((415, 523, 785, 590), ["核对筛选条件和书目证据"], process=True)
    f.arrow([(600, 590), (600, 624)])
    f.node((415, 624, 785, 690), ["返回有证据的书目或空结果"], process=True)
    f.save("recommendation-workflow.png")


def excerpt(source, first, last):
    start = next(i for i, line in enumerate(source) if first in line)
    end = next(i for i in range(start, len(source)) if last in source[i])
    raw = source[start:end + 1]
    lines = dedent("\n".join(raw)).split("\n")
    return list(enumerate(lines, start + 1))


def code_columns(text):
    return sum(2 if east_asian_width(char) in ("F", "W") else 1 for char in text)


def wrap_code(line, max_columns):
    """Only change the visual wrapping and the common indentation of each excerpt."""
    if code_columns(line) <= max_columns:
        return [line]
    indent = min(len(line) - len(line.lstrip()) + 4, 16)
    output, remaining, prefix = [], line, ""
    while code_columns(prefix + remaining) > max_columns:
        budget = max_columns - len(prefix)
        width = 0
        for char in remaining:
            budget -= code_columns(char)
            if budget < 0:
                break
            width += 1
        allowed = remaining[:width]
        cut = max(allowed.rfind(" "), allowed.rfind(",") + 1, allowed.rfind("."))
        if cut < width // 2:
            cut = width
        output.append(prefix + remaining[:cut].rstrip())
        remaining, prefix = remaining[cut:].lstrip(), " " * indent
    return [*output, prefix + remaining]


def draw_code(draw, part, y, mono, cjk):
    x = px(100)
    ascent, descent = mono.getmetrics()
    baseline = px(y) + (ascent - descent) / 2
    cell_width = mono.getlength("M")
    # Consolas does not include the Chinese text and punctuation used in Java strings.
    for char in part:
        font = mono if char.isascii() else cjk
        if char != " ":
            draw.text((round(x), round(baseline)), char, font=font, fill=INK, anchor="ls")
        x += cell_width * code_columns(char)


def code(fonts, filename, source_name, ranges):
    relative = Path(source_name)
    path = JAVA / relative if len(relative.parts) == 1 else ROOT / relative
    source = path.read_text(encoding="utf-8").splitlines()
    sections = [excerpt(source, first, last) for first, last in ranges]
    rows = []
    sample = Figure(1, *fonts)
    mono = sample.font(fonts[2], 27)
    cjk = sample.font(fonts[0], 27)
    max_columns = int(px(1076) / mono.getlength("M"))
    for section in sections:
        if rows:
            rows.append(("...", ""))
        for number, line in section:
            for i, part in enumerate(wrap_code(line, max_columns)):
                rows.append((str(number) if i == 0 else "", part))
    header, step = 65, 35
    height = header + (len(rows) + 1) * step
    f = Figure(height, *fonts)
    f.line([(14, 13), (1186, 13), (1186, height - 12), (14, height - 12), (14, 13)], RULE, 1)
    f.line([(14, 55), (1186, 55)], RULE, 1)
    f.line([(84, 55), (84, height - 12)], "#b5b9be", 1)
    f.text(32, 35, relative.name, size=23, bold=True, anchor="lm")
    line_ranges = "、".join(f"{section[0][0]}–{section[-1][0]}" for section in sections)
    f.text(1168, 35, f"第 {line_ranges} 行", size=19, color=LABEL, anchor="rm")
    for i, (number, part) in enumerate(rows):
        y = header + (i + 0.5) * step
        f.text(68, y, number, size=18, color="#505050", anchor="rm")
        draw_code(f.draw, part, y, mono, cjk)
    f.save(filename)


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--cjk-font", type=Path, default=WINDOWS_FONTS / "msyh.ttc")
    parser.add_argument("--bold-font", type=Path, default=WINDOWS_FONTS / "msyhbd.ttc")
    parser.add_argument("--mono-font", type=Path, default=WINDOWS_FONTS / "consola.ttf")
    args = parser.parse_args()
    fonts = (args.cjk_font, args.bold_font, args.mono_font)
    OUTPUT.mkdir(parents=True, exist_ok=True)
    context(fonts)
    loans(fonts)
    recommendations(fonts)
    index_data_flow(fonts)
    loan_workflow(fonts)
    entities(fonts)
    search_workflow(fonts)
    code(fonts, "code-role-access.png", "LibrarySecurity.java", [
        ('.requestMatchers("/api/admin/**")', ".anyRequest().denyAll())"),
    ])
    code(fonts, "code-loan-stock.png", "Loans.java", [
        ('long id = sql.insert(db.sql("""', "return get(id, 0);"),
        ("catalog.lock(key.bookId());", "return get(id, ownerId);"),
    ])
    code(fonts, "code-index-text.png", "BookEmbeddings.java", [
        ("static String sourceText(", '.filter(Objects::nonNull).collect(Collectors.joining("\\n"));'),
    ])
    code(fonts, "code-index-version.png", "BookEmbeddings.java", [
        ("private boolean save(IndexProfile profile", "profile, document, source, vector).update();"),
    ])
    code(fonts, "code-exact-title.png", "BookRecommendations.java", [
        ("String title = RecommendationTitleLookup.requestedTitle(query);", "return Result.of(MatchMode.EXACT_TITLE, items);"),
    ])
    code(fonts, "code-vector-rank.png", "BookRecommendations.java", [
        ("static List<Match> rank(", ".limit(CANDIDATE_LIMIT)"),
        ("private static double similarity(", "dot / Math.sqrt("),
    ])
    code(fonts, "code-catalog-candidates.png", "CatalogDiscovery.java", [
        ("private static List<Rooted> topicPool(", "if (anchors.isEmpty()) return List.of();"),
    ])
    code(fonts, "code-topic-evidence.png", "CatalogDiscovery.java", [
        ('var supported = matches.stream().<BookRecommendations.Match>map', "return supported.isEmpty() ? matches : supported;"),
    ])
    code(fonts, "code-chat-directions.png", "CatalogDiscovery.java", [
        ("var plan = directions(query, intent.topic(), planner.explore(", "lists.add(directionHits("),
    ])
    code(fonts, "code-chat-selection.png", "ChatCatalogRecommendations.java", [
        ("var selected = planner.selectBooks(query, choices);", "ids = selected.stream().distinct().toList();"),
        ("var current = catalog.recommendationBooks(category, availableOnly, ids)", "return BookRecommendations.Result.of(CHAT_ONLY, items);"),
    ])
    code(fonts, "code-conversation-followup.png", "RecommendationConversations.java", [
        ("if (directions.contains(query))", "if (newTopic.find()"),
        ("String rewrite = planner.followUp", "return BookRecommendations.validatedQuery(rewrite);"),
    ])
    code(fonts, "code-conversation-write.png", "RecommendationConversationStore.java", [
        ("var availableOnly = Boolean.TRUE.equals(input.availableOnly());",
         'param("owner", owner).param("number", number).update();'),
    ])
    code(fonts, "code-editorial-fallback.png", "Editorial.java", [
        ("var manual = picks(day, false);", "if (!manual.isEmpty()) return manual;"),
        ("if (!popular.isEmpty()) return popular;", '.query(DailyPick.class).list();'),
    ])
    code(fonts, "code-password-reset.png", "Accounts.java", [
        ("void resetPassword(long actor", '.param("password", encodePassword(password)).param("id", id).update();'),
    ])
    code(fonts, "code-auth-session.png", "LibraryJwt.java", [
        ("if (token.getId() == null", ".ifPresent(row -> {"),
    ])
    code(fonts, "code-catalog-query.png", "frontend/src/views/Catalog.vue", [
        ("function categoryLink(id)", 'return { name: "catalog", query };'),
        ('if (query.open === "book"', "return;"),
    ])
    code(fonts, "code-catalog-isbn.png", "Catalog.java", [
        ('String value = raw.replaceAll', '== value.charAt(12)'),
    ])
    code(fonts, "code-catalog-stock-edit.png", "Catalog.java", [
        ("var old = lock(id);", 'param("available", input.stockTotal() - borrowed)'),
    ])
    code(fonts, "code-category-delete.png", "Catalog.java", [
        ("void deleteCategory(long actor", '"CATEGORY_DELETED"'),
    ])
    code(fonts, "code-catalog-import.png", "CatalogImport.java", [
        ('var shelf = "A"', "added++;"),
    ])
    code(fonts, "code-loan-replay.png", "Loans.java", [
        ("var previous = byRequest(request.checkoutRequestId());", "return replay(previous.get(), actor, request);"),
        ("private LoanView replay(", "return get(key.id(), 0);"),
    ])
    code(fonts, "code-loan-analysis-window.png", "LoanAnalysis.java", [
        ('if (days != 7 && days != 30)', '.mapToObj(i -> new Day(start.plusDays(i), borrowed[i], returned[i])).toList();'),
        ("private OffsetDateTime boundary", ".withOffsetSameInstant(ZoneOffset.UTC);"),
    ])
    code(fonts, "code-index-jobs.png", "BookIndexJobs.java", [
        ("if (state == IndexState.READY)", "return QUEUED;"),
        ("@Scheduled(initialDelay", "var report = index.refreshPending(model);"),
    ])
    code(fonts, "code-embedding-validation.png", "QwenEmbeddingClient.java", [
        ("var vectors = new float[count][];", "return List.of(vectors);"),
    ])
    code(fonts, "code-chat-supplement.png", "RecommendationSupplement.java", [
        ("double floor = Math.max", "var supplemented = interleave(lists);"),
        ("return supplemented.isEmpty() ? baseline : supplemented;", "return baseline;"),
    ])
    code(fonts, "code-chat-json.png", "ChatQueryPlanner.java", [
        ('var choice = envelope.path("choices")', 'return plan;'),
    ])
    code(fonts, "code-recommendation-rate-limit.png", "RecommendationRateLimit.java", [
        ("synchronized void charge", "counts.put(account, count + 1);"),
    ])
    code(fonts, "code-conversation-directions.png", "RecommendationConversationStore.java", [
        ("var directions = new LinkedHashMap<String, Long>();", "return new DirectionMenu(root.effective()"),
    ])
    code(fonts, "code-conversation-holdings.png", "RecommendationConversationStore.java", [
        ("var current = live.get(item.bookId());", "item.evidenceField(), item.evidenceExcerpt());"),
    ])
    code(fonts, "code-conversation-scroll.png", "frontend/src/views/Recommendations.vue", [
        ("function detailLink(book, number)", "turn: number"),
        ("async function restorePosition(cached, target, explicit)", "pane.scrollTop = pane.scrollHeight;"),
    ])
    code(fonts, "code-conversation-retry.png", "frontend/src/views/Recommendations.vue", [
        ("const base = { query, ...filters,", "retry = submission;"),
    ])
    code(fonts, "code-announcement-visibility.png", "Editorial.java", [
        ("Announcement setVisibility(long actor", "return announcement(id, true);"),
    ])
    code(fonts, "code-account-role-change.png", "Accounts.java", [
        ('if (role != existing.role() && db.sql', '"ACCOUNT_CHANGED"'),
    ])
    code(fonts, "code-local-chat-watch.png", "scripts/rag/Start-LocalChat.ps1", [
        ("while (-not $backend.WaitForExit(500))", "$null = $process.WaitForExit(5000)"),
    ])
    code(fonts, "code-message-constraints.png", "sql/migrations/mysql/V5__recommendation_conversations.sql", [
        ("PRIMARY KEY (conversation_id, turn_no, speaker)", "ON DELETE CASCADE"),
    ])
    print(f"Training report figures: {OUTPUT}")


if __name__ == "__main__":
    main()
