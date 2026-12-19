-- Add three Chinese-titled demo books to each category. Run after 01-insert-catalog.sql.
-- Existing books and stock are left intact. Run one import session at a time.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

SET @balanced_catalog = '[
  {"category":"艺术与建筑","title":"摄影师的视界","author":"迈克尔·弗里曼","summary":"围绕摄影构图和画面设计，分析怎样通过取景、视觉重量和组织线条引导观看。","toc":"画框与取景；视觉重量和平衡；点线面构成；色彩关系；摄影构图"},
  {"category":"艺术与建筑","title":"美国摄影用光教程","author":"菲尔·亨特、史蒂文·比维尔、保罗·福奎","summary":"从光的性质解释摄影布光，用反射规律分析玻璃、金属和人像的照明。","toc":"摄影用光；漫反射与镜面反射；金属布光；玻璃布光；人像布光"},
  {"category":"艺术与建筑","title":"园冶","author":"计成","summary":"明代造园著作，讨论园林选址、空间安排和如何把园外景色纳入园中。","toc":"园林相地；立基；屋宇与廊亭；掇山；借景"},
  {"category":"文学","title":"受戒","author":"汪曾祺","summary":"小说写水乡少年明海与小英子的日常交往，通过风物和对话描写乡镇生活。","toc":"水乡风物；民间生活；明海与小英子；乡土小说"},
  {"category":"文学","title":"呼兰河传","author":"萧红","summary":"通过儿童的记忆叙述东北小城的后园、邻里和风俗，并写到小团圆媳妇的命运。","toc":"小城童年；祖父的后园；民俗；市镇生活；人物命运"},
  {"category":"文学","title":"海底两万里","author":"儒勒·凡尔纳","summary":"科幻小说讲述阿龙纳斯等登上鹦鹉螺号，与尼摩船长一同探索海底。","toc":"鹦鹉螺号；海底旅程；尼摩船长；科学幻想；海洋冒险"},
  {"category":"科学与自然","title":"物种起源","author":"查尔斯·达尔文","summary":"从人工选择、个体差异和生存竞争解释物种如何通过自然选择发生演变。","toc":"人工选择；变异；生存竞争；自然选择；物种分化；地理分布"},
  {"category":"科学与自然","title":"盲眼钟表匠","author":"理查德·道金斯","summary":"通过自然选择与累积变化解释复杂生物结构如何形成，介绍渐进演化的思路。","toc":"渐进演化；累积选择；生物复杂性；生物适应；计算模拟"},
  {"category":"科学与自然","title":"元素的盛宴","author":"山姆·基恩","summary":"沿元素周期表讲述元素发现、同位素和元素性质与日常生活之间的联系。","toc":"元素周期表；化学元素发现；同位素；元素性质；科学史"},
  {"category":"历史与人文","title":"唐代政治史述论稿","author":"陈寅恪","summary":"从统治集团、族群与政治势力的变化讨论唐代政治史，涉及内政与对外关系。","toc":"唐代统治集团；种族与文化；唐代内政；政治革命；对外关系"},
  {"category":"历史与人文","title":"翦商","author":"李硕","summary":"结合考古材料和传世文献，讲述商代祭祀制度、周人发展及周革商命的历史。","toc":"殷墟与甲骨；商代祭祀；人祭；周族发展；商周更替"},
  {"category":"历史与人文","title":"万物：源于中国的艺术和技艺","author":"雷德侯","summary":"研究中国艺术生产如何通过重复组合的单元形成多样成品，从文字、器物和兵马俑讨论制作方法。","toc":"中国工艺史；模件与重复组合；兵马俑；青铜器；文字和印刷"},
  {"category":"计算机与技术","title":"Python数据科学手册","author":"杰克·万托布拉斯","summary":"用 Python 工具完成数据清洗、可视化和统计建模。适合学过 Python 的读者进入数据科学。","toc":"NumPy 数组；pandas 数据清洗和聚合；Matplotlib 图表；scikit-learn 机器学习"},
  {"category":"计算机与技术","title":"C陷阱与缺陷","author":"安德鲁·凯尼格","summary":"从词法、运算符、链接和可移植性解释 C 语言里一些看似合理却会出错的写法。","toc":"C 语言进阶；运算符优先级；指针；数组与字符串；链接；可移植性"},
  {"category":"计算机与技术","title":"实战Java高并发程序设计","author":"葛一鸣、郭超","summary":"从 Java 线程与同步入手，讲解如何利用线程池、无锁算法和并发容器编写程序。","toc":"Java 并发编程；线程；锁与同步；线程池；并发容器；无锁操作；并行模式"},
  {"category":"心理与成长","title":"拖延心理学","author":"简·博克、莱诺拉·袁","summary":"分析拖延与害怕失败、完美主义及时间感的关系，提供观察拖延和分解任务的方法。","toc":"拖延动机；对失败的恐惧；完美主义；时间估计；任务分解"},
  {"category":"心理与成长","title":"自卑与超越","author":"阿尔弗雷德·阿德勒","summary":"用个体心理学讨论自卑感、生活目标、人际合作和社会兴趣。","toc":"自卑感；补偿；童年经验；社会兴趣；工作与人际合作"},
  {"category":"心理与成长","title":"象与骑象人","author":"乔纳森·海特","summary":"用大象和骑象人的比喻说明直觉、情绪与理性之间的关系，讨论幸福感、关系和意义。","toc":"直觉与理性；情绪；幸福感；人际关系；美德与意义"},
  {"category":"经济与管理","title":"看得见的手","author":"小艾尔弗雷德·钱德勒","summary":"从美国铁路、通信和制造业发展说明现代企业如何以管理层协调生产和分销。","toc":"企业史；铁路管理；大规模生产；多部门组织；职业经理人"},
  {"category":"经济与管理","title":"精益创业","author":"埃里克·莱斯","summary":"讲解初创团队怎样通过最小可行产品验证假设，并利用用户反馈迭代或调整方向。","toc":"最小可行产品；验证性学习；构建测量学习；创新核算；转型"},
  {"category":"经济与管理","title":"竞争战略","author":"迈克尔·波特","summary":"提供分析行业结构和企业竞争位置的框架，讨论竞争力量及常用的竞争战略。","toc":"行业结构；五种竞争力量；成本领先；差异化；集中战略"},
  {"category":"语言与写作","title":"修辞学发凡","author":"陈望道","summary":"用汉语例子说明词句怎样随语境表达不同效果，讨论常用辞格及组织表达的方法。","toc":"汉语修辞；语境；比喻；排比；反复；积极修辞与消极修辞"},
  {"category":"语言与写作","title":"谈美书简","author":"朱光潜","summary":"以书信形式讨论审美经验、文艺创作和欣赏的方法，帮助读者理解文学与艺术批评。","toc":"审美活动；文艺创作；文学欣赏；艺术形式；美学书信"},
  {"category":"语言与写作","title":"好好说话","author":"马薇薇等","summary":"按沟通场景讲解表达与回应，涉及对话中的提问、协商和公开讲话。","toc":"沟通；说服；谈判；演讲；回应与提问"},
  {"category":"生活与健康","title":"睡眠革命","author":"尼克·利特尔黑尔斯","summary":"以运动员的恢复实践为例，讨论睡眠节律、环境和日间短时休息。","toc":"睡眠节律；睡眠环境；日间休息；运动恢复"},
  {"category":"生活与健康","title":"中国居民膳食指南","author":"中国营养学会","summary":"总结不同食物类别和日常搭配的公共营养建议，介绍平衡膳食宝塔及不同人群的饮食要点。","toc":"平衡膳食；谷物与蔬果；适量饮食；控油控盐；不同人群膳食"},
  {"category":"生活与健康","title":"整理的艺术","author":"小山龙介","summary":"讨论日常工作与生活中的物品、资料和信息管理，用分类和归档降低寻找成本。","toc":"物品整理；文件归档；信息分类；生活空间；工作效率"},
  {"category":"教育与职业","title":"为什么学生不喜欢上学？","author":"丹尼尔·威林厄姆","summary":"用认知心理学解释学生为何可能回避思考，以及背景知识、练习和记忆如何影响课堂学习。","toc":"课堂学习；背景知识；工作记忆；练习与迁移；个体差异"},
  {"category":"教育与职业","title":"学会提问","author":"尼尔·布朗、斯图尔特·基利","summary":"以分步问题帮助学生检视论点、理由、假设和证据，适合训练批判性阅读。","toc":"批判性思维；结论与理由；歧义；隐含假设；证据；因果推断"},
  {"category":"教育与职业","title":"搞定：无压工作的艺术","author":"戴维·艾伦","summary":"介绍把待办从脑中移到外部系统的方法，用收集、理清、组织和回顾确定下一步行动。","toc":"个人任务管理；收集箱；下一步行动；项目清单；每周回顾"}
]';

INSERT INTO book (category_id, title, author, summary, toc_summary, shelf_location, stock_total, stock_available, status)
SELECT c.id, seed.title, seed.author, seed.summary, seed.toc, '待登记', 5, 5, 'ACTIVE'
FROM JSON_TABLE(@balanced_catalog, '$[*]' COLUMNS (
    category_name VARCHAR(80) PATH '$.category',
    title VARCHAR(240) PATH '$.title',
    author VARCHAR(180) PATH '$.author',
    summary TEXT PATH '$.summary',
    toc TEXT PATH '$.toc'
)) seed
JOIN book_category c ON c.name = seed.category_name
WHERE NOT EXISTS (
    SELECT 1 FROM book b WHERE b.title = seed.title AND b.author = seed.author
);
SELECT ROW_COUNT() AS books_added;
