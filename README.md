# 校园图书馆

Vue 3、Vue Router 和 Vite 前端，Spring Boot 4.2 JSON API 后端，MySQL 8 业务数据库。当前提供馆藏、账号、公告、今日推荐、柜台借还、借阅分析和审计。智能荐书页已支持语义检索、分类和可借筛选。馆员可以查询索引状态并重建单本索引。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `frontend/` | Vue 前端、页面和静态资源 |
| `backend/` | Spring Boot 后端、`pom.xml` 和测试 |
| `sql/` | `migrations/` 放 Flyway 迁移，`mysql/` 放手动执行的 SQL，`seed/` 放导入数据 |
| `docs/` | [页面设计](docs/design/PLAN.md)、[RAG 实施计划](docs/rag/RAG_PLAN.md)、[全馆藏检索改造方案](docs/rag/CATALOG_RETRIEVAL_PLAN.md)、[Chat 补搜评测](docs/rag/RAG_CHAT_COMPUTING_EVALUATION.md)和[待办](docs/TODO.md) |
| `scripts/` | MySQL 初始化和账号工具、向量接口检查、RAG 评测题集、页面验收脚本 |
| `data/` | 本机配置、密钥和 H2 演示数据库，已排除在 Git 之外 |

Flyway 迁移由 Maven 从 `sql/migrations/` 打包进后端 JAR，应用启动时自动执行。`sql/mysql/` 中的建库和数据导入脚本按需手动执行。

## 本地开发

后端使用 JDK 17 和 Maven 3.6.3 或更高版本。先在 MySQL 8.0.16+ 创建 `campus_library` 数据库和仅对此项目库授权的账号。无需使用 MySQL root 作为应用账号。

MySQL 是默认数据库。配置 `LIBRARY_DB_USER`、`LIBRARY_DB_PASSWORD`、`LIBRARY_ADMIN_PASSWORD` 环境变量，也可以复制 [MySQL 配置示例](sql/mysql/mysql-local.example.properties)为 `data/mysql-local.properties` 后填写。环境变量优先。`LIBRARY_DB_URL` 默认指向本地 `127.0.0.1:3306/campus_library`。Flyway 启动时建表，已有管理员密码不会被覆盖。默认关闭自助注册。

在**项目根目录**启动后端，让应用读取 `data/` 下的本机配置：

```powershell
mvn -f backend/pom.xml clean package
java -jar backend/target/campus-library-0.1.0-SNAPSHOT.jar
```

也可运行 `mvn -f backend/pom.xml spring-boot:run`。在 IntelliJ IDEA 中应导入 `backend/pom.xml`，运行配置的工作目录使用项目根目录。

在另一个终端启动前端，使用 Node.js 20.19+ 或 22.12+：

```powershell
cd frontend
npm ci
npm run dev
```

页面在 `http://127.0.0.1:5173`，Vite 将 `/api` 转发到 `127.0.0.1:8080`。`npm run build` 生成独立的 `frontend/dist`。部署时由静态站点托管该目录，页面路由回退到 `index.html`，同站点的 `/api/` 转发给 Spring Boot，让 JWT Cookie 与 CSRF 行为保持一致。后端不提供 SPA 页面。

## JWT 登录

登录或学生注册成功后，后端签发有效期为 30 分钟的 HS256 JWT，通过仅供 `/api` 使用的 HttpOnly、SameSite=Lax Cookie 返回；前端不保存或读取 JWT。每次请求查验签名、有效期以及账号当前状态和权限。登出撤销本次 JWT；修改密码、重置密码、停用账号或更改角色会让该账号旧 JWT 失效。当前未实现自动续期，过期后需要重新登录。

本机开发未配置密钥时，进程启动会生成随机密钥，重启需重新登录。部署时通过秘密配置设置 `LIBRARY_JWT_SECRET`（至少 32 个随机字节的 Base64 编码，不提交到仓库），并启用 HTTPS 和 `LIBRARY_SECURE_COOKIES=true`。Flyway V3 创建 JWT 撤销记录表；V4 创建借出、归还时间索引。

## 今日推荐

馆员和超级管理员可以按日期添加、编辑和移除手动推荐。读者优先看到当天已上架的手动书单；没有可展示的手动条目时，按北京时间统计含当天在内近 30 个自然日的借阅次数，从已上架、当前有可借库存的书中推荐最多 6 本。已归还的借阅也计入热度；次数相同，最近被借过的排在前面。

没有符合条件的热门图书时，显示最近入库的可借书目，标为「馆藏精选」。自动书单在读取时计算，不写入手动书单，不调用 AI。

## 千问文本向量

在千问 AI 平台的 API Key 页面创建**按量付费**密钥。DashScope 是项目后端使用的文本向量接口格式。参见平台的[获取 API Key](https://platform.qianwenai.com/docs/api-reference/preparation/api-key)和[DashScope 文本向量](https://platform.qianwenai.com/docs/api-reference/text-embedding/dashscope-embedding)文档。获取密钥后，可在项目根目录用一条示例文本验证模型权限：

```powershell
pwsh -NoProfile -File .\scripts\rag\Test-QwenEmbedding.ps1
```

脚本使用当前终端的 `DASHSCOPE_API_KEY`，或提示隐藏输入。成功时显示 `Status=200`、模型名和 `Dimensions=1024`。若平台返回模型不支持，可用 `-Model text-embedding-v4` 单独验证同一端点。

验证通过后，在本机 `data/mysql-local.properties` 添加下列配置，或设置同名环境变量：

```properties
LIBRARY_EMBEDDING_ENABLED=true
DASHSCOPE_API_KEY=
# DASHSCOPE_EMBEDDING_MODEL=qwen3.7-text-embedding-flash
# DASHSCOPE_EMBEDDING_DIMENSIONS=1024
# LIBRARY_EMBEDDING_MIN_SIMILARITY=0.4
```

在 `DASHSCOPE_API_KEY` 的等号后填写真实密钥。同时配置正式库账号和密码，确认书目已上架，再在项目根目录的 PowerShell 7 运行首轮索引：

```powershell
java -jar .\backend\target\campus-library-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql --spring.main.web-application-type=none --library.embedding.build-index=true
```

Flyway 会应用 `V2` 迁移。索引命令每批最多处理 10 本，并报告上架数 `active`、符合索引条件数 `eligible`、已有有效索引数 `current`、本次写入数 `saved`、处理中资料变更需重跑的数量 `changed`、调用失败时剩余待处理数 `pending`。重复执行会跳过有效索引。后端启用向量功能时，每 30 秒检查一次待更新的上架书目，每次最多补 10 本，有失败会在后续检查中重试。也可以在「馆员工作台 → 馆藏 → 荐书索引」查看状态并重建单本索引。

索引完成后按本地开发步骤启动前后端，登录后进入「智能荐书」。也可用已登录的会话及 CSRF 令牌向 `POST /api/recommendations` 提交 `{"query":"我没学过摄影，想学怎么构图","availableOnly":false}`。项目默认阈值为 `0.4`，正式馆藏试用配置为 `0.45`，后续按独立评测结果调整。当前页面展示相关书目、库存和馆藏原文。可选的 Chat 查询补搜配置见下文；生成推荐理由仍未接入真实模型。

查看 [检索评测报告](docs/rag/RAG_EVALUATION.md) 及复跑命令，比较阈值对候选召回和误推荐的影响。

### 配置 Chat 查询补搜

默认关闭。在项目根目录的 `data/chat-local.properties` 填写以下配置，再重启 Java 后端。`data/` 已列入 Git 忽略目录。也可以通过同名环境变量配置：

```properties
LIBRARY_CHAT_ENABLED=true
LIBRARY_CHAT_URL=https://your-provider.example/v1
LIBRARY_CHAT_API_KEY=
LIBRARY_CHAT_MODEL=
```

URL 可填服务商提供的基础地址（例如以 `/v1` 结尾），后端会自动补上 `/chat/completions`；已填完整地址也可以。模型填服务商的模型 ID。接口须支持 Bearer Key、非流式 `messages` 请求和文本 `choices[0].message.content` 响应。具体需求的补搜把通过输入校验的阅读需求发给配置的 Chat 服务，最多生成三条补充搜索词。开启方向探索后，宽泛需求会同时发送一批候选书目的书名、简介片段和目录短语。不需要改数据库或重建索引。

试用时可以对比「我想学 Java」「我想学习进阶的 Java 知识」「我已经掌握 Java 基础，想学习线程池」和「馆里有《Effective Java》吗？」。明确书名直接查馆藏，具体需求已有足够匹配时直接返回。Chat 调用失败会走本地馆藏回退。关闭 `LIBRARY_CHAT_ENABLED` 并重启即可停用补搜。

### 使用本机 Qwen3.5 4B

Windows 上可使用 [llama.cpp](https://github.com/ggml-org/llama.cpp/releases) 的 `llama-server.exe`（支持 `--sleep-idle-seconds`）和 [Qwen3.5-4B-Q4_K_M.gguf](https://huggingface.co/ggml-org/Qwen3.5-4B-GGUF)。NVIDIA 显卡可选 CUDA 版，将配套的 `cudart` 包解压到 `llama-server.exe` 同一目录。启动脚本默认从 `D:\LocalModels\llama.cpp\` 和 `D:\LocalModels\Qwen3.5-4B\` 读取文件；可用 `-ModelRoot` 指定另一目录。在项目根目录运行：

```powershell
Copy-Item scripts/rag/chat-llamacpp.example.properties data/chat-llamacpp.properties
mvn -f backend/pom.xml spring-boot:run
```

第一条只在首次配置时执行。已有本地配置的机器可以添加 `LIBRARY_CHAT_MANAGE_LOCAL_PROCESS=true`，让后端启动时自动运行模型脚本。在 IDEA 运行 `LibraryApplication` 也会生效，工作目录使用项目根目录。停止后端时，它启动的模型进程也会退出。需要独立运行模型时，可以手动执行 `.\scripts\rag\Start-LocalChat.ps1`，后端会复用已经在运行的服务。

本地配置覆盖 MySQL 模式下 `data/chat-local.properties` 的 Chat 设置；移走 `data/chat-llamacpp.properties` 并重启后端就能恢复原配置。模型服务只监听 `127.0.0.1:18081`，本机接口可不设密钥，推理关闭思考模式。默认闲置 60 秒卸载模型，下次请求时重新加载；本地读取超时设为 20 秒。服务未启动或调用失败时，荐书继续使用馆藏回退。向量接口与索引沿用原配置。

### 按方向探索馆藏

在 `data/chat-local.properties` 中增加 `LIBRARY_DISCOVERY_ENABLED=true` 并重启后端，即可开启。它与 `LIBRARY_CHAT_ENABLED` 是两个开关：前者启用主题和目录证据筛选，后者允许调用模型规划搜索方向。改为 `LIBRARY_DISCOVERY_ENABLED=false` 即可回到原有荐书逻辑。

宽泛主题按原句、主题短语和馆藏文字召回候选。开启 Chat 补搜后，模型可从最多 20 本候选中提出代表书。后端核对原主题、书目 ID 和目录出处，再与本地结果合并。单次补搜为空、失效或超时，会返回完整的本地结果。方向探索的 Chat 读取超时默认 8 秒，可通过 `LIBRARY_CHAT_DISCOVERY_TIMEOUT_SECONDS` 配置。每个方向展示一本代表书，最多三个方向，点选可继续查询。无需迁移数据库或重建现有索引。见 [全分类对照评测](docs/rag/CATALOG_BROAD_EVALUATION.md)。

智能荐书页面按账号保存对话，可从左侧打开历史、继续追问，也可从图书详情回到原对话。历史由 Flyway V5 建表；读取历史不会调用模型。接口、上下文和保存规则见 [智能荐书对话](docs/rag/RECOMMENDATION_CONVERSATIONS.md)。

## 导入书目

### 手动执行 MySQL SQL

项目正式业务库为 `127.0.0.1:3306/campus_library`。首次建库时，用 MySQL 管理员执行 [00-create-database.sql](sql/mysql/00-create-database.sql)。将结果中的项目账号密码填入 `data/mysql-local.properties` 的 `LIBRARY_DB_PASSWORD`、将 `LIBRARY_DB_USER` 设为 `campus_library_app`，并按本地开发步骤启动一次后端，让 Flyway 建表。已经配置好项目账号且完成迁移时，跳过建库步骤。

执行 [01-insert-catalog.sql](sql/mysql/01-insert-catalog.sql) 导入 10 个分类、120 条候选书目。空库首次导入返回 `categories_added = 10`、`books_added = 120`。重复执行不会覆盖已有书目。新书目默认下架、库存为零。

要批量上架这 120 条书目，在暂停馆藏编辑时，进入正式 MySQL `campus_library` 执行 [03-publish-catalog.sql](sql/mysql/03-publish-catalog.sql)。仅在 120 条全部匹配时更新，不更改库存。结果为 `OK` 且 `active_seed_books = 120` 表示此批书目已全部上架。

要补充「计算机与技术」分类，执行 [04-expand-computing-catalog.sql](sql/mysql/04-expand-computing-catalog.sql)。该文件在已有分类下新增 39 条含简介和目录摘要的上架书目，其中包括额外补充的 9 本 Java、Python 和 C 语言书。每本初始总库存和可借库存均为 5，书架位置待登记。重复执行会跳过已有的书名和作者组合，不会重置库存。导入后用上文的索引命令补齐向量。

第二批扩充见 [05-expand-catalog.sql](sql/mysql/05-expand-catalog.sql)：计算机与技术 26 本，其他九个分类共 14 本。每本附中文简介和目录摘要，以 5 册上架。脚本按现有分类名匹配，重复执行不会覆盖旧书目；导入后补齐向量索引。

全分类扩充见 [06-expand-balanced-catalog.sql](sql/mysql/06-expand-balanced-catalog.sql)。10 个分类各新增 3 本中文书名的书，每本有中文简介和目录摘要，初始总库存与可借库存均为 5。已存在的书目和库存保留，导入后补齐向量索引。

专项园林书目见 [07-expand-garden-catalog.sql](sql/mysql/07-expand-garden-catalog.sql)。补充《中国古典园林史》和《苏州古典园林》，分别覆盖园林史和园林实例。两本均以 5 册上架，导入后补齐向量索引。

执行 [02-insert-accounts.sql](sql/mysql/02-insert-accounts.sql) 可导入初始演示账号（10 名学生、3 名馆员和 1 名超级管理员）。这是首批演示数据，现有数据库中的账号不依赖此脚本。先在项目根目录的交互式 `pwsh` 运行：

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\mysql\New-AccountHashes.ps1
```

工具使用已经构建的项目 JAR。按提示选择两个不同的密码，先在同一个 MySQL 会话中执行工具输出的两条 `SET` 语句，再执行账号文件。工具不把明文密码写入文件或 SQL；账号文件不会重置已有密码。手动 SQL 不生成应用操作审计或借阅记录。

### 通过应用导入

先用 `admin` 登录并创建用于导入审计的馆员账号，例如 `librarian`。没有现成账号时可用下方的批量建号选项。在项目根目录运行：

```powershell
java -jar backend/target/campus-library-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql --spring.main.web-application-type=none --library.import-catalog=sql/seed/catalog.json --library.import-actor=librarian
```

导入以书名和作者识别已有书目，不覆盖原数据。120 条候选书目默认下架且库存为零，须由馆员核实实际馆藏、位置与册数后上架。导入不生成虚假的借阅记录，完成后进程退出。

首次批量建账号时，可在同一条命令加 `--library.import-accounts=true`，并另行设置 `LIBRARY_INITIAL_ACCOUNT_PASSWORD`。它会补齐 `20260001` 至 `20260010` 及 `librarian`、`librarian02`、`librarian03`，既有账号不重置密码。管理员使用单独的 `LIBRARY_ADMIN_PASSWORD` 初始化。批量密码只用于初始登录，分发账号后更换。

也可用 `.\scripts\mysql\Initialize-MySql.ps1` 首次初始化本地 MySQL 并导入初始书目及演示账号。脚本需要先构建后端 JAR，运行时会交互询问密码。

馆员登录后，可在「馆藏 → 新增图书」录入书目，上架后学生可检索。「公告 → 新建公告」可保存草稿或立即发布；列表支持编辑、发布和撤回，撤回后正文作为草稿保留。

学生可在图书详情的「馆藏与借阅」区登记本人借阅，确认后立即开始计算借期并更新可借册数。交还实体书后，可在「我的借阅」确认还书并查看归还日期；馆员柜台借还仍可用。

登录后可在右上角「个人中心」验证原密码并修改自己的密码。超级管理员可在「系统后台 → 账号」重置学生或馆员密码。密码变更会让目标账号的旧 JWT 失效。

## 接口概览

- 鉴权：`GET /api/auth/csrf` 获取 CSRF 令牌，写请求带返回的 `headerName` 和 `token`，并保留响应设置的 Cookie。`POST /api/auth/login` 使用表单字段 `username`、`password`；`POST /api/auth/register` 使用 JSON。登录、注册和登出后重新获取 CSRF 令牌。
- 密码：`PUT /api/auth/password` 接收 `currentPassword` 和 `newPassword`。`PUT /api/admin/users/{id}/password` 接收 `newPassword`，不能重置超级管理员账号。两种操作都记入审计，日志不包含密码。
- 读者：`GET /api/books` 使用 `q`、`field`、`mode`、`categoryId`、`page`、`size`；另有馆藏详情、分类、今日书单、公告和本人借阅。
- 借阅分析：`GET /api/loan-analysis?days=7` 或 `days=30`（默认），三个角色登录后可查看全馆汇总。按北京时间分日统计借出和归还；热门榜仅列在架书，分类按图书现有分类汇总历史借出。页面用 ECharts 展示趋势和分布，不返回学生身份或明细。
- 学生借出：`POST /api/me/loans` 接收 `bookId`、`checkoutRequestId`，仅为当前学生借出，重试复用同一 UUID。`GET /api/me/loans/current/{bookId}` 返回该生对这本书的未归还记录，没有记录时返回 204。
- 学生还书：`POST /api/me/loans/{id}/return` 仅归还本人借阅记录，在借和逾期均可归还；重复请求返回已归还的记录，不重复回补库存。
- 馆员：`/api/librarian/` 管理分类、馆藏、日荐、公告、借阅。借出用 `checkoutRequestId` 去重，重试须复用原 UUID。
- 馆员荐书索引：`GET /api/librarian/books/{id}/index-status` 查询状态，`POST /api/librarian/books/{id}/reindex` 提交单本重建。重建在后台运行，同一本书的进行中请求会合并。
- 公告状态：`PATCH /api/librarian/announcements/{id}` 仅更新 `published`；`PUT` 编辑标题和正文时可省略 `published`，保留原发布状态。
- 系统管理：`/api/admin/users` 管理学生和馆员，`/api/admin/audit-logs` 查询审计。超级管理员不会自动获得馆员权限。
- 智能荐书：`POST /api/recommendations` 接收 `query`、可选分类 `categoryId` 和可借筛选 `availableOnly`，返回最多三本和 `matchMode`。明确查询带书名号的单本书（如「馆里有《边城》吗？」）走 `EXACT_TITLE`，直接查上架馆藏，不调用模型；没有符合条件的同名书则返回 `NO_MATCH`，精确命中的 `score` 为 `null`。一般主题走 `SEMANTIC`。开启全馆藏探索后，宽泛主题走 `DISCOVERY`（书目可附 `direction`），信息不足走 `CLARIFY`。语义检索关闭、索引未就绪、向量服务不可用分别返回 `503` 和对应错误码。

版画来源和视觉参考记在 [页面设计](docs/design/PLAN.md)。标题字体随前端打包，资源来自 `@fontsource-variable/noto-serif-sc@5.3.1`，许可证见 [OFL](frontend/public/assets/fonts/noto-serif-sc/LICENSE)。
