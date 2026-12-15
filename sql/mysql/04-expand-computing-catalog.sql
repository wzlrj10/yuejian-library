-- Adds public records with five available copies to the existing computing category.
-- Run after Flyway and the base catalog, one import session at a time.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

SET @computing_books = '[
  {"title":"Spring Boot in Practice","author":"Somnath Musib","summary":"用 Java 搭建 Spring Boot 后端，结合实例讲解如何配置应用、连接数据库、编写 REST API 和接入 Spring Security。适合学过 Java 基础、想把课程项目做成可运行服务的读者。","toc":"自动配置与配置管理；Spring Data 数据访问；REST 接口；Spring Security；Actuator 与部署"},
  {"title":"Head First Design Patterns","author":"Eric Freeman、Elisabeth Robson","summary":"用 Java 示例解释为什么代码一改需求就牵动很多地方，以及如何用组合、接口和设计模式降低耦合。适合学过面向对象、准备改善课程项目结构的读者。","toc":"策略与观察者；装饰器与工厂；命令与适配器；状态与代理；组合优先"},
  {"title":"Java Concurrency in Practice","author":"Brian Goetz、Tim Peierls、Joshua Bloch、Joseph Bowbeer、David Holmes、Doug Lea","summary":"讲解 Java 多线程中的共享状态、内存可见性和任务调度。适合已写过 Java 程序、想理解线程安全、线程池与并发程序故障的读者。","toc":"线程安全；对象发布；锁与原子变量；执行器与线程池；Java 内存模型"},
  {"title":"Fluent Python","author":"Luciano Ramalho","summary":"面向已经会写 Python 的读者，从对象协议、迭代、数据结构和异步编程解释怎样写出符合语言惯例的程序。适合进阶学习，不以零基础语法为主。","toc":"Python 数据模型；序列与映射；一等函数；迭代器与生成器；异步与并发"},
  {"title":"The Rust Programming Language","author":"Steve Klabnik、Carol Nichols","summary":"从 Rust 的基本语法进入所有权、借用和生命周期，解释编译器怎样约束内存访问。适合会一门编程语言、想学习 Rust 系统编程的读者。","toc":"Cargo 与模块；所有权与借用；泛型、trait 与生命周期；错误处理；智能指针和无畏并发"},
  {"title":"Learning Go","author":"Jon Bodner","summary":"用 Go 的类型、接口与错误处理建立语言基础，进而学习 goroutine 和 channel。适合有编程经验、准备用 Go 写后端或工具程序的读者。","toc":"基础类型与复合类型；函数和指针；接口；错误处理；goroutine、channel 与 context"},
  {"title":"Eloquent JavaScript","author":"Marijn Haverbeke","summary":"从表达式、函数和对象学起，逐步进入浏览器交互与异步代码。适合想通过小练习掌握 JavaScript 基础，并写出能与用户交互的网页的读者。","toc":"JavaScript 基础语法；函数与数据结构；对象与模块；异步编程；DOM 与浏览器事件；Node.js"},
  {"title":"Learning TypeScript","author":"Josh Goldberg","summary":"为会 JavaScript 的读者解释 TypeScript 如何发现类型错误，以及如何为对象、函数和第三方代码建立类型。适合正在把前端项目迁移到 TypeScript 的人。","toc":"联合类型与收窄；数组与元组；接口与类；泛型；声明文件与项目配置"},
  {"title":"Learning React","author":"Alex Banks、Eve Porcello","summary":"以函数组件为主线讲 React 如何把界面拆成可复用部分，以及如何管理组件数据和页面导航。适合有 JavaScript 基础、想动手做一个交互式网页的读者。","toc":"JSX 与组件；React Hooks；状态与上下文；组件测试；React Router"},
  {"title":"Vue.js设计与实现","author":"霍春阳","summary":"以 Vue.js 3 为例拆解响应式更新和渲染过程，适合已经用 Vue 开发过页面、想读懂框架源码并理解组件更新机制的读者。","toc":"响应式系统；渲染器；虚拟 DOM 与 Diff；组件实现；模板编译与服务端渲染"},
  {"title":"算法导论","author":"Thomas H. Cormen、Charles E. Leiserson、Ronald L. Rivest、Clifford Stein","summary":"用伪代码和数学论证系统学习算法，重点是复杂度、正确性和数据结构如何配合。适合已经学过编程、想扎实掌握动态规划或图算法的读者。","toc":"渐近复杂度；排序与散列；树结构；动态规划与贪心；最短路径与最大流"},
  {"title":"深入理解计算机系统","author":"Randal E. Bryant、David R. O’Hallaron","summary":"从程序员视角追踪 C 程序如何从源代码变成机器指令，并理解缓存、虚拟内存和并发对实际运行的影响。适合有 C 语言基础、准备补计算机系统底层的学生。","toc":"数据表示与机器代码；处理器与存储层次；链接；虚拟内存；系统 I/O 与并发"},
  {"title":"操作系统导论","author":"Remzi H. Arpaci-Dusseau、Andrea C. Arpaci-Dusseau","summary":"把操作系统分成虚拟化、并发和持久化三个主题，用进程、线程和文件系统解释系统如何分配资源。适合学过基础编程、希望理解调度、分页与锁的学生。","toc":"进程与 CPU 调度；地址空间与分页；线程、锁与条件变量；文件系统；持久化"},
  {"title":"计算机网络：自顶向下方法","author":"James F. Kurose、Keith W. Ross","summary":"从网页和应用层需求出发向下讲解网络协议，适合想弄清一次网页访问中 HTTP、DNS、TCP 和路由分别做了什么的学生。","toc":"HTTP 与 DNS；TCP、UDP 与拥塞控制；IP 与路由；链路层与局域网；无线网络"},
  {"title":"The Linux Command Line","author":"William Shotts","summary":"从终端基本操作起步，介绍怎样查文件、管理权限、组合命令和写 Shell 脚本。适合第一次在 Linux 下做项目或维护开发环境的学生。","toc":"目录与文件操作；权限与进程；重定向和管道；文本处理；Bash 脚本"},
  {"title":"High Performance MySQL","author":"Silvia Botros、Jeremy Tinley","summary":"针对已经会写 SQL 的开发者，讲怎样理解 MySQL 索引与查询执行，并从监控、复制和高可用角度定位性能问题。适合需要优化实际项目数据库的人。","toc":"MySQL 架构与监控；数据类型；索引设计；查询性能；复制、备份与高可用"},
  {"title":"Redis in Action","author":"Josiah L. Carlson","summary":"围绕缓存、排行榜和任务队列等用例讲 Redis 数据结构与应用设计。适合会连接数据库、想理解什么时候用 Redis 以及如何管理过期数据的读者，书中示例使用 Python。","toc":"字符串、哈希与有序集合；缓存与过期；发布订阅；事务与并发；持久化与复制"},
  {"title":"Fundamentals of Data Engineering","author":"Joe Reis、Matt Housley","summary":"从数据产生到分析使用梳理数据工程生命周期，说明怎样选择批处理、流处理、存储和编排方案。适合想设计数据管道、而不是只学一个框架的人。","toc":"源系统与数据摄取；数据存储；转换与建模；数据服务；编排、治理与安全"},
  {"title":"Kafka: The Definitive Guide","author":"Gwen Shapira、Todd Palino、Rajini Sivaram、Krit Petty","summary":"解释 Kafka 如何用主题、分区和消费者组传输事件，并指导读者理解消息保留、投递语义和集群运维。适合想给应用加入消息队列或搭建实时数据管道的人。","toc":"生产者与消费者；分区、偏移量与消费者组；复制与可靠投递；Kafka Connect；监控"},
  {"title":"Pro Git","author":"Scott Chacon、Ben Straub","summary":"从日常版本控制入门，解释 Git 如何记录提交，以及小组如何通过分支、合并和远程仓库协作。适合第一次多人做项目，或想弄清冲突和历史整理的人。","toc":"提交与历史；分支与合并；远程仓库；分布式协作；变基与 Git 内部机制"},
  {"title":"Docker Deep Dive","author":"Nigel Poulton","summary":"帮助开发者理解容器怎样封装应用及运行环境，并区分镜像、容器、网络和卷。适合准备把本地项目打包成 Docker 镜像、通过 Compose 启动多个依赖的人。","toc":"镜像与容器；Dockerfile 与构建；网络与数据卷；Docker Compose；容器安全基础"},
  {"title":"Kubernetes: Up and Running","author":"Brendan Burns、Joe Beda、Kelsey Hightower、Lachlan Evenson","summary":"在容器基础上讲解怎样把应用部署到 Kubernetes 集群，让服务可发现、可扩缩，并滚动发布新版本。适合已有 Docker 经验、想学习容器编排的人。","toc":"Pod 与 ReplicaSet；Deployment 与滚动更新；Service 与服务发现；配置与密钥；Job 与应用发布"},
  {"title":"Site Reliability Engineering","author":"Betsy Beyer、Chris Jones、Jennifer Petoff、Niall Richard Murphy（编）","summary":"从服务运营角度介绍如何设定可衡量的可靠性目标、减少重复运维工作，并组织告警值守和故障复盘。适合想了解生产服务稳定性和 SRE 实践的人。","toc":"服务等级目标与错误预算；监控与告警；值班；应急响应；无责复盘"},
  {"title":"Real-World Cryptography","author":"David Wong","summary":"面向软件开发者介绍哈希、数字签名、认证加密和 TLS 的作用。适合希望理解消息如何验证完整性、连接如何保护数据，以及如何选择成熟协议的读者。","toc":"哈希与消息认证；认证加密；密钥交换；数字签名；TLS 与密码应用"},
  {"title":"Hands-On Machine Learning with Scikit-Learn, Keras, and TensorFlow","author":"Aurélien Géron","summary":"用 Python 练习从准备数据到训练和评估模型的过程，涵盖常见机器学习方法和神经网络。适合会 Python、想亲手完成分类或回归实验的读者。","toc":"端到端建模；分类与回归；集成方法与降维；Keras 神经网络；TensorFlow 训练"},
  {"title":"AI Engineering","author":"Chip Huyen","summary":"讲解如何用基础模型搭建实际 AI 应用，包括模型选择、评估、提示设计和检索增强生成。适合有编程经验、想理解大模型应用的质量、延迟和成本权衡的读者。","toc":"基础模型选型；应用评估；提示工程；RAG 与代理；微调和推理优化"},
  {"title":"LLM Engineer’s Handbook","author":"Paul Iusztin、Maxime Labonne","summary":"以一个大语言模型应用贯穿数据准备、向量检索、模型评估和部署。适合正在做知识库问答，想把 RAG 的索引流程和在线推理接起来的读者。","toc":"文档处理与向量索引；RAG 检索与推理管道；监督微调；模型评估；部署与 LLMOps"},
  {"title":"Computer Graphics from Scratch","author":"Gabriel Gambetta","summary":"从像素和光线出发，用可逐步实现的算法解释三维图形如何渲染为屏幕图像。适合已有基础编程经验、想写一个小型软件渲染器的人。","toc":"光线追踪；照明与反射；投影与三角形；光栅化与深度缓冲；着色与纹理"},
  {"title":"Making Embedded Systems","author":"Elecia White","summary":"从资源有限的微控制器出发讨论固件设计，帮助读者理解怎样连接外设、处理事件和定位时序问题。适合掌握 C 基础、准备做嵌入式项目的学生。","toc":"处理器与外设；固件结构；定时器与中断；通信接口；调试与资源管理"},
  {"title":"Android Programming: The Big Nerd Ranch Guide","author":"Bryan Sills、Brian Gardner、Kristin Marsicano、Chris Stewart","summary":"使用 Kotlin 逐步完成 Android 应用，讲解页面生命周期、界面状态、本地存储和网络请求。适合会 Kotlin 基础、准备做第一个 Android 项目的读者。","toc":"Activity 与 Fragment；界面与列表；生命周期和状态保存；Room 数据库；网络与测试"},
  {"title":"Java核心技术 卷 I：基础知识","author":"Cay S. Horstmann","summary":"系统梳理 Java 语法、对象与类、继承和标准库，适合学过一点编程、想从 Java 基础过渡到独立编写程序的读者。","toc":"Java 基础语法；对象与类；继承与接口；异常；泛型、集合与并发"},
  {"title":"Effective Java","author":"Joshua Bloch","summary":"通过一条条可独立阅读的实践建议，解释怎样设计稳定的 Java API，减少可变对象、泛型和集合使用中的错误。适合已经熟悉 Java 语法，开始维护较大代码库的开发者。","toc":"创建与销毁对象；equals 和 hashCode；类与接口；泛型和枚举；异常与并发"},
  {"title":"Modern Java in Action","author":"Raoul-Gabriel Urma、Mario Fusco、Alan Mycroft","summary":"为已熟悉 Java 的读者介绍函数式写法，讲解如何用 lambda 和 Stream 对一批对象做筛选、分组和聚合，并比较顺序和并行处理。","toc":"Lambda 与方法引用；Stream 流；Collector 分组与聚合；并行流；CompletableFuture 与 Java 模块"},
  {"title":"Python编程快速上手：让繁琐工作自动化","author":"Al Sweigart","summary":"面向零基础读者，从编写第一段 Python 程序学起，再练习批量重命名文件、搜索文本和处理 Excel 工作簿。适合想用脚本省掉重复操作的人。","toc":"Python 零基础入门；流程控制与函数；列表与字典；正则表达式；文件与 Excel 自动化"},
  {"title":"利用Python进行数据分析","author":"Wes McKinney","summary":"使用 NumPy 和 pandas 处理表格数据，讲如何读入 CSV、填补或去除缺失值、合并数据并做分组统计。适合已经会写一些 Python、准备做数据分析作业的读者。","toc":"NumPy 数组；pandas Series 与 DataFrame；数据读写与清洗；合并、分组与聚合；时间序列"},
  {"title":"Python Testing with pytest","author":"Brian Okken","summary":"用 Python 项目演示怎么写可重复运行的测试，如何用 fixture 准备数据，以及怎样把同一用例应用于多种输入。适合已会写 Python，想为自己的程序补单元测试的读者。","toc":"pytest 断言；fixture 作用域；参数化测试；标记与筛选；测试覆盖率"},
  {"title":"C Primer Plus","author":"Stephen Prata","summary":"适合 C 语言零基础入门或跟着学校课程自学。例子和练习从变量、循环、函数起步，再进入数组、指针、字符串、结构体与文件处理。","toc":"C 语言基础语法；循环与函数；数组和指针入门；字符串；结构体与文件输入输出"},
  {"title":"C程序设计语言","author":"Brian W. Kernighan、Dennis M. Ritchie","summary":"用简短的 C 程序演示语言的基本表达方式，适合学过一点 C 语言、想复习函数、数组和指针关系的读者。示例也能用来练习字符串和文件的处理。","toc":"类型与运算符；控制流；函数；指针与数组；结构体；输入输出"},
  {"title":"Modern C","author":"Jens Gustedt","summary":"从较新的 C 语言标准理解类型、对象生命周期、指针与内存模型。适合已经会写基础 C 程序、想进一步掌握可移植程序和多线程的读者。","toc":"类型与表达式；数组和指针；对象生命周期；资源管理；内存模型与线程"}
]';

START TRANSACTION;

INSERT INTO book (category_id, title, author, summary, toc_summary, shelf_location, stock_total, stock_available, status)
SELECT category.id, incoming.title, incoming.author, incoming.summary, incoming.toc,
       '书架位置待登记', 5, 5, 'ACTIVE'
FROM book_category AS category
CROSS JOIN JSON_TABLE(@computing_books, '$[*]' COLUMNS (
    source_order FOR ORDINALITY,
    title VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs PATH '$.title' ERROR ON EMPTY,
    author VARCHAR(140) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs PATH '$.author' ERROR ON EMPTY,
    summary TEXT PATH '$.summary' ERROR ON EMPTY,
    toc TEXT PATH '$.toc' ERROR ON EMPTY
)) AS incoming
WHERE category.name = '计算机与技术'
  AND NOT EXISTS (
      SELECT 1 FROM book AS existing
      WHERE existing.title = incoming.title AND existing.author = incoming.author
  )
ORDER BY incoming.source_order;

SET @computing_books_added = ROW_COUNT();
COMMIT;

SELECT @computing_books_added AS books_added,
       (SELECT COUNT(*) FROM book_category WHERE name = '计算机与技术') AS target_category_found;
