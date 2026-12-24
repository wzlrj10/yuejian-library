# 阅见 · 校园图书馆

阅见是一个校园图书馆管理和智能荐书平台。读者可以查馆藏、借还书、查看推荐理由，并在荐书对话中追问。馆员可以维护书目和库存、办理柜台借还和发布公告。超级管理员可以管理账号和查看审计记录。

![阅见首页](docs/screenshots/home.jpg)

## 快速体验

使用 **JDK 17、Maven 3.9+ 和 Node.js 22.12+**。从仓库根目录运行以下命令。演示模式使用本地 H2，首次启动生成示例书目，基础功能无需 MySQL 或模型密钥。

```bash
mvn -f backend/pom.xml clean package
java -jar backend/target/campus-library-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo
```

在另一个终端运行：

```bash
cd frontend
npm ci
npm run dev
```

打开 `http://127.0.0.1:5173`。可以注册一个学生账号，搜索「时间简史」并尝试借还。账号使用 6 至 20 位数字，密码至少 10 个字符。若要体验后台，在**首次启动**时附加 `--library.admin-password=your-demo-password` 并替换成自选密码，然后以 `admin` 登录。演示模式用于本机，数据保存在 `data/`。

## 体验完整荐书

完整运行使用 MySQL 8 和 Flyway。先按[配置指南](docs/setup.md)建库，填写本机配置后启动后端，再导入馆藏。从界面手动添加的书目也可进入索引。向量服务配置完成后，建议测试「我已经会写 Java，想学线程池、锁和 Java 内存模型」。启用 Chat 补搜后，还可以对比宽泛问法以及点选方向后的结果。

- **馆藏检索**支持已知书名、作者、ISBN 和分类。默认配置允许基础查书与借阅。
- **向量荐书**使用云端文本向量和本馆书目资料。启用后需要自行配置服务凭据。
- **Chat 补搜及对话**可连接本地或远端 Chat 接口。对于询问多个阅读方向的问题，系统可分方向补充检索，并从真实馆藏里选出有目录依据的代表书。模型不可用时保留馆藏检索结果；对话历史保存在数据库。

![阅见智能荐书的追问与阅读方向](docs/screenshots/recommendation-follow-up.jpg)

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `frontend/` | Vue 3、Vite 和 ECharts 前端 |
| `backend/` | Spring Boot、Spring Security、Spring JDBC 和后端测试 |
| `sql/` | Flyway 迁移、MySQL 初始化脚本和种子书目 |
| `scripts/` | 本地开发、模型启动与检索评测工具 |
| `docs/` | [完整配置](docs/setup.md)、[检索设计](docs/rag/CATALOG_RETRIEVAL_PLAN.md)、[会话实现](docs/rag/RECOMMENDATION_CONVERSATIONS.md) |

运行 `mvn -f backend/pom.xml test` 执行后端测试，运行 `npm --prefix frontend run build` 构建前端。GitHub Actions 会执行这两项检查。

## 许可证

本项目中由项目作者拥有授权权利的代码和项目文档采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)。第三方素材及其原有许可见[素材来源](docs/assets.md)。

此前已按 MIT 发布的版本仍可依照当时附带的 [MIT 许可](https://github.com/wzlrj10/yuejian-library/blob/70609ed612f19639c9443d7f7864157c4980c018/LICENSE) 使用。
