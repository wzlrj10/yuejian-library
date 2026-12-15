-- Add the second batch of demo holdings after the base catalog and computing expansion.
-- Run one import session at a time. Existing records, including stock, are left intact.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

SET @catalog_expansion = '[
  {"category":5,"title":"Java Performance","author":"Scott Oaks","summary":"面向已经会写 Java 的开发者，用基准测试和运行数据分析 Java 程序变慢的原因。讲解如何观察 JVM 垃圾回收、内存分配和多线程负载，并比较吞吐量与延迟。","toc":"Java 性能测量与基准测试；JIT 编译；GC 日志与垃圾回收调优；堆内存分析；线程与同步"},
  {"category":5,"title":"Java Generics and Collections","author":"Maurice Naftalin、Philip Wadler","summary":"面向掌握 Java 基础的进阶读者，解释泛型为什么能帮助集合代码保持类型安全。用集合接口比较列表、映射和队列，并说明何时适合使用通配符。","toc":"Java 泛型；类型擦除与通配符；泛型方法；集合接口与实现；Map、Set 和队列"},
  {"category":5,"title":"JUnit in Action","author":"Cătălin Tudose","summary":"面向使用 Java 开发项目的读者，介绍如何用 JUnit 5 组织单元测试与集成测试，并利用测试替身隔离依赖。适合给已有 Java 项目补回归测试。","toc":"JUnit Jupiter；断言和测试生命周期；参数化测试；Mockito 测试替身；测试覆盖与集成测试"},
  {"category":5,"title":"Spring Start Here","author":"Laurentiu Spilca","summary":"面向掌握 Java 基础、刚接触 Spring 的读者，从容器中的对象如何创建和装配讲起，再做 Web 服务和数据库访问。适合理解 Spring Boot 项目里的依赖注入。","toc":"Spring 容器与 Bean；依赖注入；切面；Spring MVC 和 REST；事务与数据访问"},
  {"category":5,"title":"Effective Python","author":"Brett Slatkin","summary":"通过独立的 Python 编程建议说明语言的常见陷阱，以及如何让已有程序更清楚、更易维护。适合会写 Python、想进阶掌握生成器、容器与并发的读者。","toc":"Python 惯用写法；列表与字典；推导式和生成器；类与继承；并发与并行"},
  {"category":5,"title":"Robust Python","author":"Patrick Viafore","summary":"为需要维护中大型 Python 项目的读者介绍类型注解、接口和测试。重点是用静态类型表达数据约束，尽早发现重构引入的错误。","toc":"Python 类型注解和静态分析；协议与结构化子类型；自定义类型；测试策略；可扩展代码"},
  {"category":5,"title":"Architecture Patterns with Python","author":"Harry Percival、Bob Gregory","summary":"用 Python 项目讲怎样把业务逻辑和数据库等外部依赖分开，方便测试并降低改动成本。适合已经做过 Python 后端、希望实践领域建模的读者。","toc":"领域模型；仓储模式；工作单元与事务；服务层；事件与消息总线"},
  {"category":5,"title":"FastAPI","author":"Bill Lubanovic","summary":"用 Python 和 FastAPI 开发 Web API，讲解如何用类型注解校验请求、组织路由和访问数据。适合会写 Python、准备制作接口服务的小组。","toc":"FastAPI 路由与依赖注入；Pydantic 数据校验；异步接口；数据访问；API 测试"},
  {"category":5,"title":"Effective C","author":"Robert C. Seacord","summary":"面向已经学习过 C 语言语法的读者，讲怎样写出行为明确、容易移植的 C 程序，并识别整数转换、数组越界、指针和动态内存管理中的常见错误。","toc":"C 类型与对象生命周期；整数与类型转换；数组和指针；动态内存分配；C 程序的可移植性"},
  {"category":5,"title":"Expert C Programming: Deep C Secrets","author":"Peter van der Linden","summary":"用系统编程实例说明 C 语言声明、数组和指针、段错误及链接过程。适合写过 C 程序、想理解指针与数组为何有时相似却不能互换的读者。","toc":"C 声明与类型；数组与指针差别；编译和链接；内存布局；段错误与调试"},
  {"category":5,"title":"C++ Primer","author":"Stanley B. Lippman、Josée Lajoie、Barbara E. Moo","summary":"从 C++ 的类型、表达式和类开始，系统介绍标准库容器和泛型编程。适合有少量编程经验、希望通过完整例子掌握 C++ 基础的学生。","toc":"C++ 基础语法；引用和指针；类与拷贝控制；标准库容器；模板与泛型算法"},
  {"category":5,"title":"Effective Modern C++","author":"Scott Meyers","summary":"面向已熟悉 C++ 基础的读者，结合代码解释现代 C++ 的类型推导、智能指针、移动语义和并发接口，帮助避免不必要的拷贝与所有权混乱。","toc":"auto 和类型推导；智能指针；右值引用与移动语义；完美转发；lambda 与并发"},
  {"category":5,"title":"Database Internals","author":"Alex Petrov","summary":"沿着数据库读写路径拆解数据如何在磁盘上组织、索引怎样定位记录，以及多个节点如何保持一致。适合了解 SQL 后继续学习存储引擎的读者。","toc":"数据库存储引擎；B 树与页结构；写前日志；LSM 树；分布式复制与共识"},
  {"category":5,"title":"SQL Performance Explained","author":"Markus Winand","summary":"为已经会写 SQL 的开发者解释查询为何变慢，结合执行计划比较索引扫描、连接、排序与分页的成本。内容可用于理解不同关系数据库的索引优化。","toc":"SQL 索引结构；复合索引与过滤条件；连接方法；排序与分组；索引与分页"},
  {"category":5,"title":"PostgreSQL: Up and Running","author":"Regina O. Obe、Leo S. Hsu","summary":"介绍用 PostgreSQL 建库、写查询和维护数据库的步骤，涵盖进阶 SQL、索引与扩展。适合从其他关系数据库迁移过来，或者准备把课程项目接上 PostgreSQL 的学生。","toc":"PostgreSQL 安装与管理；查询和常用数据类型；索引；自定义函数；备份与恢复"},
  {"category":5,"title":"Observability Engineering","author":"Charity Majors、Liz Fong-Jones、George Miranda","summary":"从线上服务难以复现的故障出发，介绍怎样记录结构化事件并使用分布式追踪定位慢请求，帮助开发者改善系统的可观测性。","toc":"可观测性与监控；结构化事件；高基数字段；分布式追踪；生产系统排错"},
  {"category":5,"title":"Terraform: Up and Running","author":"Yevgeniy Brikman","summary":"用 Terraform 练习把服务器、网络和数据库等基础设施写成可审查的代码。适合了解云服务、想把部署过程变成可重复操作的读者。","toc":"基础设施即代码；Terraform 状态文件；模块；团队工作流；基础设施测试"},
  {"category":5,"title":"Learning eBPF","author":"Liz Rice","summary":"介绍 eBPF 如何在 Linux 内核事件发生时收集信息，解释 eBPF 程序和用户态工具的关系。适合学习 Linux 系统观测、网络监控和性能诊断的读者。","toc":"Linux 内核事件与挂载点；BPF 映射；验证器；可移植性；网络与系统观测"},
  {"category":5,"title":"Build a Large Language Model (From Scratch)","author":"Sebastian Raschka","summary":"用 Python 和 PyTorch 从零构建 GPT 风格的大语言模型。适合掌握 Python、想自己实现自注意力、训练循环和指令微调以理解模型内部原理的读者。","toc":"分词与嵌入；自注意力和多头注意力；GPT 网络结构；预训练；分类与指令微调"},
  {"category":5,"title":"Hands-On Large Language Models","author":"Jay Alammar、Maarten Grootendorst","summary":"从词元、文本向量和 Transformer 的工作方式讲起，再用案例把已有大语言模型用于分类、语义搜索和检索增强生成。适合做知识库问答和向量检索的学生。","toc":"文本向量与 Transformer；文本分类与聚类；语义搜索；检索增强生成 RAG；模型微调"},
  {"category":5,"title":"Designing Machine Learning Systems","author":"Chip Huyen","summary":"面向要把机器学习模型接入实际服务的读者，讨论怎么抽样、建立数据管道、安排部署、观察数据漂移并判断何时重新训练。","toc":"训练数据与特征工程；离线和在线推理；部署策略；数据分布变化；监控与持续训练"},
  {"category":5,"title":"CSS in Depth","author":"Keith J. Grant","summary":"面向已经会写网页样式的人，解释 CSS 样式优先级、继承、布局和动画如何协作。适合想用 Flexbox 和 Grid 搭建稳定桌面布局并调试样式问题的前端开发者。","toc":"层叠与继承；盒模型；Flexbox 与 CSS Grid；响应式布局；过渡与动画"},
  {"category":5,"title":"You Don’t Know JS Yet: Get Started","author":"Kyle Simpson","summary":"从 JavaScript 语言本身出发，重新梳理已经接触过的基础概念，为理解后续深入主题准备术语和例子。适合写过脚本但对类型和作用域还不够熟悉的读者。","toc":"JavaScript 的语言特性；值与类型；函数和比较；代码组织；作用域与闭包预览"},
  {"category":5,"title":"Programming Rust","author":"Jim Blandy、Jason Orendorff、Leonora F. S. Tindall","summary":"面向已经会一门编程语言的读者，系统解释如何使用 Rust 写可靠的系统程序。着重讲所有权、借用和错误处理，以及安全共享并发数据的方法。","toc":"Rust 所有权与借用；引用和生命周期；trait 与泛型；迭代器；多线程与异步"},
  {"category":5,"title":"The Go Programming Language","author":"Alan A. A. Donovan、Brian W. Kernighan","summary":"通过命令行工具、网络服务等程序介绍 Go 的语言特性。适合想理解 Go 接口、错误处理和 goroutine 如何配合 channel 的读者。","toc":"Go 数据类型与函数；方法与接口；goroutine 和 channel；包管理；测试与反射"},
  {"category":5,"title":"TCP/IP Illustrated, Volume 1","author":"Kevin R. Fall、W. Richard Stevens","summary":"用协议交互和抓包视角说明 TCP/IP 网络如何传输数据。适合已学过网络基础，想理解连接建立、重传、拥塞控制和网络排障的读者。","toc":"IPv4 与 IPv6；ARP 和 ICMP；UDP 与 DNS；TCP 握手、重传和流量控制；拥塞控制"},
  {"category":1,"title":"Color and Light","author":"James Gurney","summary":"面向绘画和插画初学者，用自然光和人造光的案例解释光线如何改变物体的颜色与体积感，可用于练习阴影、反光和画面气氛。","toc":"光源与光影；局部色与环境色；色彩关系；户外光照；绘画中的视觉效果"},
  {"category":1,"title":"写给大家看的设计书","author":"Robin Williams","summary":"给没有美术或设计背景的读者讲版面如何变得容易阅读。通过修改示例说明对比、重复、对齐和亲密性，适合做海报、幻灯片或传单。","toc":"版面设计四原则；对比；重复；对齐；亲密性；字体搭配"},
  {"category":2,"title":"三体","author":"刘慈欣","summary":"一部科幻小说。科学家遭遇异常事件，一个看似虚构的游戏揭示来自遥远星系的文明困境，地球随后面临如何回应外星接触的问题。","toc":"科学探索；三体行星；外星文明；第一次接触；人类选择"},
  {"category":2,"title":"克拉拉与太阳","author":"石黑一雄","summary":"由一位陪伴型人工智能讲述她与少女家庭的经历。小说从机器观察人的有限视角讨论陪伴、情感、技术选择与人是谁。","toc":"人工智能陪伴；第一人称叙事；家庭关系；技术伦理；人与机器"},
  {"category":3,"title":"The Sixth Extinction","author":"Elizabeth Kolbert","summary":"从两栖动物、海洋生物等案例出发，说明人类活动怎样改变生物的栖息条件，并把眼前的物种消失放进地球以往大灭绝的历史中比较。","toc":"物种灭绝；生物多样性；海洋酸化；栖息地破碎化；人类活动与生态演变"},
  {"category":3,"title":"What If?","author":"Randall Munroe","summary":"用物理知识、估算和图解处理看似荒诞的假设，演示如何把一个难以直接回答的问题拆成可计算的部分。适合喜欢科学趣题的非专业读者。","toc":"物理数量级估算；速度与能量；引力；天体问题；科学推理"},
  {"category":4,"title":"中国通史","author":"吕思勉","summary":"把制度、经济和社会生活的专题叙述与历代政治史结合，帮助读者在了解王朝更迭的同时，理清古代中国的制度和日常社会变化。","toc":"中国历史概览；婚姻和宗族；财产与赋税；教育与选举；历代政治沿革"},
  {"category":4,"title":"显微镜下的大明","author":"马伯庸","summary":"从明代档案中的基层案件切入，讨论田赋、登记制度和地方纷争。适合想从具体事件了解明代地方治理与普通人处境的读者。","toc":"明代地方行政；田赋争议；户籍文书；地方诉讼；档案叙事"},
  {"category":6,"title":"The Happiness Trap","author":"Russ Harris","summary":"用日常情境解释为什么越想压住不愉快的念头，有时越难放松。书中围绕接纳、注意当下与价值选择提出练习，适合想理解情绪与念头关系的读者。","toc":"接纳与承诺疗法 ACT；认知解离；觉察当下；价值澄清；承诺行动"},
  {"category":7,"title":"贫穷的本质","author":"Abhijit V. Banerjee、Esther Duflo","summary":"通过发展经济学的实地研究观察贫困家庭如何做出教育、借贷和储蓄决定，并比较不同公共政策的实际效果。适合希望用证据理解贫困问题的读者。","toc":"家庭决策；教育投入；风险和保险；小额信贷与储蓄；随机试验与政策评估"},
  {"category":8,"title":"Bird by Bird","author":"Anne Lamott","summary":"从写作时常见的拖延和完美主义说起，介绍怎样写出粗糙的第一稿、设计人物并通过反复修改推进作品。适合开始写故事却难以下笔的读者。","toc":"短小写作任务；第一稿；人物与情节；对话；反馈与修订"},
  {"category":9,"title":"The Food Lab","author":"J. Kenji López-Alt","summary":"通过家庭厨房实验解释火候、含水量和食材结构对烹饪结果的影响，帮助读者理解煎蛋、煎肉和乳化酱汁为什么会成功或失败。","toc":"厨房实验；传热与火候；鸡蛋；肉类烹饪；乳化和酱汁"},
  {"category":10,"title":"Teach Like a Champion","author":"Doug Lemov","summary":"给教师和实习教师介绍可直接练习的课堂方法，重点是让更多学生参与提问与讨论，并及时看见他们是否真正理解。","toc":"课堂常规；检查理解；提问与反馈；学生参与；阅读和讨论"},
  {"category":10,"title":"The First 90 Days","author":"Michael D. Watkins","summary":"为刚入职或刚接手新团队的人提供过渡思路，讨论如何了解组织、和上级对齐目标、建立工作关系，并在前三个月做成早期项目。","toc":"职业过渡；加速学习；与上级对齐；早期成果；团队评估"}
]';

START TRANSACTION;

INSERT INTO book (category_id, title, author, summary, toc_summary, shelf_location, stock_total, stock_available, status)
SELECT category.id, incoming.title, incoming.author, incoming.summary, incoming.toc,
       '书架位置待登记', 5, 5, 'ACTIVE'
FROM JSON_TABLE(@catalog_expansion, '$[*]' COLUMNS (
    source_order FOR ORDINALITY,
    category_number INT PATH '$.category' ERROR ON EMPTY,
    title VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs PATH '$.title' ERROR ON EMPTY,
    author VARCHAR(140) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs PATH '$.author' ERROR ON EMPTY,
    summary TEXT PATH '$.summary' ERROR ON EMPTY,
    toc TEXT PATH '$.toc' ERROR ON EMPTY
)) AS incoming
JOIN book_category AS category ON category.name = ELT(incoming.category_number,
    '艺术与建筑', '文学', '科学与自然', '历史与人文', '计算机与技术',
    '心理与成长', '经济与管理', '语言与写作', '生活与健康', '教育与职业')
WHERE NOT EXISTS (
    SELECT 1 FROM book AS existing
    WHERE LOWER(existing.title) = LOWER(incoming.title) AND LOWER(existing.author) = LOWER(incoming.author)
)
ORDER BY incoming.source_order;

SET @expansion_books_added = ROW_COUNT();
COMMIT;

SELECT @expansion_books_added AS books_added;
