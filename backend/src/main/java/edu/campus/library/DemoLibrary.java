package edu.campus.library;

import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(10)
@Profile("demo & !postgres & !mysql")
class DemoLibrary implements ApplicationRunner {
    private final Accounts accounts;
    private final Catalog catalog;
    private final Editorial editorial;
    private final LibrarySettings settings;

    DemoLibrary(Accounts accounts, Catalog catalog, Editorial editorial, LibrarySettings settings) {
        this.accounts = accounts;
        this.catalog = catalog;
        this.editorial = editorial;
        this.settings = settings;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        accounts.bootstrap();
        long admin = accounts.byLogin(settings.adminLogin()).orElseThrow().id();
        var staff = accounts.byLogin("librarian").orElse(null);
        if (staff != null) {
            return;
        }
        long clerk = accounts.create(admin, new NewAccount("librarian", "馆员", "LibraryDemo2026!", Role.LIBRARIAN)).id();
        if (accounts.byLogin("20260001").isEmpty()) {
            accounts.create(admin, new NewAccount("20260001", "林同学", "LibraryDemo2026!", Role.STUDENT));
        }
        long art = catalog.createCategory(clerk, new CategoryInput("艺术与建筑", 10)).id();
        long fiction = catalog.createCategory(clerk, new CategoryInput("文学", 20)).id();
        long science = catalog.createCategory(clerk, new CategoryInput("科学与自然", 30)).id();
        long history = catalog.createCategory(clerk, new CategoryInput("历史与人文", 40)).id();
        var titles = List.of(
                new Title(art, "观看之道", "约翰·伯格", "重新审视我们如何观看绘画、摄影与日常图像。", "A-02", 4),
                new Title(fiction, "看不见的城市", "伊塔洛·卡尔维诺", "马可·波罗讲述一系列虚构城市，也讲述记忆、欲望与语言。", "B-12", 3),
                new Title(science, "时间简史", "史蒂芬·霍金", "从黑洞、宇宙起源和时间之箭出发，走近现代物理学的问题。", "C-04", 5),
                new Title(art, "建筑的永恒之道", "克里斯托弗·亚历山大", "从门廊、街道和公共空间思考建筑如何承载日常生活。", "A-06", 2),
                new Title(history, "文艺复兴时期的意大利文化", "雅各布·布克哈特", "从城市、文化与社会生活理解意大利文艺复兴。", "D-03", 2),
                new Title(fiction, "博尔赫斯小说集", "豪尔赫·路易斯·博尔赫斯", "关于书、迷宫和无限的短篇小说选集。", "B-05", 4),
                new Title(science, "寂静的春天", "蕾切尔·卡森", "通过生态学证据追踪化学农药如何影响生物和环境。", "C-08", 4));
        for (int i = 0; i < titles.size(); i++) {
            var t = titles.get(i);
            long id = catalog.create(clerk, new BookInput(t.category(), null, t.title(), t.author(), t.summary(),
                    null, null, t.shelf(), t.stock(), BookStatus.ACTIVE)).id();
            if (i < 3) {
                editorial.savePick(clerk, editorial.today(), id, new PickInput(t.summary(), i));
            }
        }
        editorial.create(clerk, new AnnouncementInput("图书馆开放时间", "阅览区开放时间：周一至周日 08:00–22:00。\n柜台借还时间：09:00–18:00。", true));
        editorial.create(clerk, new AnnouncementInput("本周书单：从图像到城市", "本周推荐围绕艺术、建筑与科学。请到馆藏检索查看可借册数和索书位置。", true));
    }

    private record Title(long category, String title, String author, String summary, String shelf, int stock) {}
}
