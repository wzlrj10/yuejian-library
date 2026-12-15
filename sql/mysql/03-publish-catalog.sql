-- Run once at a time while the catalog is not being edited.
-- Snapshot of the 120 imported category/title/author keys, not a blanket status update.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

SET @saved_sql_mode = @@SESSION.sql_mode;
SET SESSION sql_mode = CONCAT_WS(',', NULLIF(@saved_sql_mode, ''), 'NO_BACKSLASH_ESCAPES');
SET @publish_catalog = '[
["艺术与建筑","观看之道","约翰·伯格"],
["艺术与建筑","建筑的永恒之道","克里斯托弗·亚历山大"],
["艺术与建筑","艺术的故事","E. H. 贡布里希"],
["艺术与建筑","美的历程","李泽厚"],
["艺术与建筑","中国建筑史","梁思成"],
["艺术与建筑","城市意象","凯文·林奇"],
["艺术与建筑","美国大城市的死与生","简·雅各布斯"],
["艺术与建筑","摄影构图学","本·克莱门茨、戴维·罗森菲尔德"],
["艺术与建筑","论摄影","苏珊·桑塔格"],
["艺术与建筑","明室","罗兰·巴特"],
["艺术与建筑","设计心理学","唐纳德·诺曼"],
["艺术与建筑","像艺术家一样思考","贝蒂·艾德华"],
["文学","看不见的城市","伊塔洛·卡尔维诺"],
["文学","博尔赫斯小说集","豪尔赫·路易斯·博尔赫斯"],
["文学","呐喊","鲁迅"],
["文学","城南旧事","林海音"],
["文学","边城","沈从文"],
["文学","围城","钱锺书"],
["文学","活着","余华"],
["文学","平凡的世界","路遥"],
["文学","朝花夕拾","鲁迅"],
["文学","雅舍小品","梁实秋"],
["文学","给青年的十二封信","朱光潜"],
["文学","月亮与六便士","威廉·萨默塞特·毛姆"],
["科学与自然","时间简史","史蒂芬·霍金"],
["科学与自然","寂静的春天","蕾切尔·卡森"],
["科学与自然","宇宙","卡尔·萨根"],
["科学与自然","上帝掷骰子吗？量子物理史话","曹天元"],
["科学与自然","生命是什么","埃尔温·薛定谔"],
["科学与自然","自私的基因","理查德·道金斯"],
["科学与自然","昆虫记","让-亨利·法布尔"],
["科学与自然","所罗门王的指环","康拉德·洛伦茨"],
["科学与自然","How to Lie with Statistics","达莱尔·哈夫"],
["科学与自然","数学之美","吴军"],
["科学与自然","费马大定理","西蒙·辛格"],
["科学与自然","从一到无穷大","乔治·伽莫夫"],
["历史与人文","文艺复兴时期的意大利文化","雅各布·布克哈特"],
["历史与人文","万历十五年","黄仁宇"],
["历史与人文","中国历代政治得失","钱穆"],
["历史与人文","叫魂：1768年中国妖术大恐慌","孔飞力"],
["历史与人文","史记","司马迁"],
["历史与人文","人类简史：从动物到上帝","尤瓦尔·赫拉利"],
["历史与人文","枪炮、病菌与钢铁","贾雷德·戴蒙德"],
["历史与人文","全球通史","L. S. 斯塔夫里阿诺斯"],
["历史与人文","菊与刀","鲁思·本尼迪克特"],
["历史与人文","乡土中国","费孝通"],
["历史与人文","扫地出门","马修·德斯蒙德"],
["历史与人文","街角社会","威廉·富特·怀特"],
["计算机与技术","Python编程：从入门到实践","埃里克·马瑟斯"],
["计算机与技术","Head First Java","凯茜·西拉、伯特·贝茨"],
["计算机与技术","图解HTTP","上野宣"],
["计算机与技术","SQL必知必会","本·福达"],
["计算机与技术","数据库系统概念","阿维·西尔伯沙茨、亨利·科思、S. 苏达尚"],
["计算机与技术","数据密集型应用系统设计","马丁·克莱普曼"],
["计算机与技术","深入理解Java虚拟机","周志明"],
["计算机与技术","重构：改善既有代码的设计","马丁·福勒"],
["计算机与技术","算法图解","阿迪蒂亚·巴尔加瓦"],
["计算机与技术","机器学习","周志华"],
["计算机与技术","统计学习方法","李航"],
["计算机与技术","深度学习入门：基于Python的理论与实现","斋藤康毅"],
["心理与成长","终身成长","卡罗尔·德韦克"],
["心理与成长","思考，快与慢","丹尼尔·卡尼曼"],
["心理与成长","影响力","罗伯特·西奥迪尼"],
["心理与成长","习惯的力量","查尔斯·都希格"],
["心理与成长","掌控习惯","詹姆斯·克利尔"],
["心理与成长","少有人走的路","M. 斯科特·派克"],
["心理与成长","被讨厌的勇气","岸见一郎、古贺史健"],
["心理与成长","蛤蟆先生去看心理医生","罗伯特·戴博德"],
["心理与成长","情绪急救","盖伊·温奇"],
["心理与成长","非暴力沟通","马歇尔·卢森堡"],
["心理与成长","关键对话","科里·帕特森等"],
["心理与成长","亲密关系","罗兰·米勒"],
["经济与管理","小狗钱钱","博多·舍费尔"],
["经济与管理","邻家的百万富翁","托马斯·斯坦利、威廉·丹科"],
["经济与管理","聪明的投资者","本杰明·格雷厄姆"],
["经济与管理","高效能人士的七个习惯","史蒂芬·柯维"],
["经济与管理","卓有成效的管理者","彼得·德鲁克"],
["经济与管理","目标","艾利·高德拉特、杰夫·科克斯"],
["经济与管理","第五项修炼","彼得·圣吉"],
["经济与管理","非理性繁荣","罗伯特·席勒"],
["经济与管理","牛奶可乐经济学","罗伯特·弗兰克"],
["经济与管理","经济学原理","N. 格里高利·曼昆"],
["经济与管理","置身事内：中国政府与经济发展","兰小欢"],
["经济与管理","思考的技术","大前研一"],
["语言与写作","English Grammar in Use","Raymond Murphy"],
["语言与写作","新概念英语2","路易·亚历山大"],
["语言与写作","The Elements of Style","William Strunk Jr.、E. B. White"],
["语言与写作","On Writing Well","William Zinsser"],
["语言与写作","The Sense of Style","史蒂芬·平克"],
["语言与写作","文心","夏丏尊、叶圣陶"],
["语言与写作","文章讲话","夏丏尊、叶圣陶"],
["语言与写作","金字塔原理","芭芭拉·明托"],
["语言与写作","故事","罗伯特·麦基"],
["语言与写作","如何写论文","翁贝托·埃科"],
["语言与写作","研究是一门艺术","韦恩·布斯等"],
["语言与写作","They Say / I Say","Gerald Graff、Cathy Birkenstein"],
["生活与健康","我们为什么要睡觉","马修·沃克"],
["生活与健康","The Circadian Code","萨钦·潘达"],
["生活与健康","我们为什么会生病","伦道夫·内斯、乔治·威廉斯"],
["生活与健康","运动改造大脑","约翰·瑞迪、埃里克·哈格曼"],
["生活与健康","Running and Being","乔治·希恩"],
["生活与健康","当我谈跑步时，我谈些什么","村上春树"],
["生活与健康","盐、脂、酸、热","萨明·诺斯拉特"],
["生活与健康","食物与厨艺","哈洛德·马基"],
["生活与健康","随园食单","袁枚"],
["生活与健康","怦然心动的人生整理魔法","近藤麻理惠"],
["生活与健康","断舍离","山下英子"],
["生活与健康","瓦尔登湖","亨利·戴维·梭罗"],
["教育与职业","如何阅读一本书","莫提默·艾德勒、查尔斯·范多伦"],
["教育与职业","学习之道","芭芭拉·奥克利"],
["教育与职业","认知天性","彼得·布朗、亨利·勒迪格三世、马克·麦克丹尼尔"],
["教育与职业","刻意练习","安德斯·艾利克森、罗伯特·普尔"],
["教育与职业","深度工作","卡尔·纽波特"],
["教育与职业","斯坦福大学人生设计课","比尔·博内特、戴夫·伊万斯"],
["教育与职业","远见","布赖恩·费瑟斯通豪"],
["教育与职业","Thinking in Bets","安妮·杜克"],
["教育与职业","你的降落伞是什么颜色？","理查德·博尔斯"],
["教育与职业","Cracking the Coding Interview","Gayle Laakmann McDowell"],
["教育与职业","把时间当作朋友","李笑来"],
["教育与职业","软技能：代码之外的生存指南","约翰·桑梅兹"]
]';
SET SESSION sql_mode = @saved_sql_mode;

START TRANSACTION;

SET @matched_rows = 0, @matched_keys = 0, @matched_books = 0, @already_active = 0;
SELECT COUNT(*),
       COUNT(DISTINCT CAST(seed.category_name AS BINARY), CAST(seed.book_title AS BINARY),
                      CAST(seed.author_name AS BINARY)),
       COUNT(DISTINCT b.id),
       COUNT(CASE WHEN b.status = 'ACTIVE' THEN 1 END)
INTO @matched_rows, @matched_keys, @matched_books, @already_active
FROM JSON_TABLE(@publish_catalog, '$[*]' COLUMNS (
    category_name VARCHAR(60) PATH '$[0]' ERROR ON EMPTY ERROR ON ERROR,
    book_title VARCHAR(200) PATH '$[1]' ERROR ON EMPTY ERROR ON ERROR,
    author_name VARCHAR(140) PATH '$[2]' ERROR ON EMPTY ERROR ON ERROR
)) AS seed
JOIN campus_library.book_category AS c ON c.name = seed.category_name COLLATE utf8mb4_0900_as_cs
JOIN campus_library.book AS b ON b.category_id = c.id
    AND b.title = seed.book_title COLLATE utf8mb4_0900_as_cs
    AND b.author = seed.author_name COLLATE utf8mb4_0900_as_cs;

SET @publish_ok = (@matched_rows = 120 AND @matched_keys = 120 AND @matched_books = 120);
SET @saved_safe_updates = @@SESSION.sql_safe_updates;
SET SESSION sql_safe_updates = 0;

UPDATE campus_library.book AS b
JOIN campus_library.book_category AS c ON c.id = b.category_id
JOIN JSON_TABLE(@publish_catalog, '$[*]' COLUMNS (
    category_name VARCHAR(60) PATH '$[0]' ERROR ON EMPTY ERROR ON ERROR,
    book_title VARCHAR(200) PATH '$[1]' ERROR ON EMPTY ERROR ON ERROR,
    author_name VARCHAR(140) PATH '$[2]' ERROR ON EMPTY ERROR ON ERROR
)) AS seed ON c.name = seed.category_name COLLATE utf8mb4_0900_as_cs
    AND b.title = seed.book_title COLLATE utf8mb4_0900_as_cs
    AND b.author = seed.author_name COLLATE utf8mb4_0900_as_cs
SET b.status = 'ACTIVE',
    b.content_version = b.content_version + 1,
    b.updated_at = CURRENT_TIMESTAMP(6)
WHERE @publish_ok AND b.status = 'ARCHIVED';

SET @newly_active = ROW_COUNT();
SET SESSION sql_safe_updates = @saved_safe_updates;
COMMIT;

SELECT 120 AS expected_books,
       @matched_books AS matched_books,
       @newly_active AS newly_activated,
       @already_active + @newly_active AS active_seed_books,
       IF(@publish_ok, 'OK', 'SKIPPED: the 120 catalog keys did not match one-to-one') AS result;
SET @publish_catalog = NULL;
