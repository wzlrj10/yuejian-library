# 校园图书馆实施计划

## 本轮：完成 Java 业务

Java 17、Spring Boot、Spring Security、JDBC 和 Flyway。默认连接实际 MySQL 数据库，H2 仅用于自动化测试和显式启用的旧演示模式。向量索引留到 RAG 阶段，不绑定业务数据库。原设计稿保留，此处记录实施变更。

1. 建立数据库、JWT 登录和三个互不继承的角色。首页可访问，馆藏、智能荐书、借阅分析、今日推荐及公告数据需要登录。支持学生注册并延续登录前目标；馆员和超级管理员不开放注册。学生自助注册可通过配置关闭，学号格式验证不等于校方身份认证。
2. 完成馆藏分类、书名/作者/ISBN 检索、馆藏详情和上下架；馆员可以维护每日推荐与公告。今日推荐是人工书单，不调用 AI。
3. 完成学生在馆藏详情登记本人借阅、在个人借阅页主动还书，以及馆员柜台借还；库存、借阅状态和审计同事务写入。保留原设计的同书未还、借阅上限、逾期限制与幂等规则。
4. 用 HTTP 集成和真实数据库事务测试验收，通过后交付启动说明与接口约定。

## 前端与 RAG

独立的 Vue 3 前端和 Spring Boot API 分别构建部署。开发环境使用 Vite 代理 `/api`，部署时由前端站点反向代理该路径。桌面端包含版画长页、左侧藏书票与右侧登录表单、读者页面、馆员工作台和系统后台。顶部「智能荐书」旁新增「借阅分析」，访客登录或注册后回到原入口。RAG 已提供语义检索，真实 Chat 生成暂缓。

### 已筛选的前端案例

| 案例 | 采用的部分 |
| --- | --- |
| [Oil UI · Vesper](https://ui.oiloil.org/works/vesper-crm/) | 主参考。钴蓝建筑版画、现代导航和大面积留白。主画面用校园图书馆的建筑蚀刻图，不换成普通实景照片。 |
| [Oil UI · Astrom](https://ui.oiloil.org/en/works/astrom/) | 同是版画风，参考细线插画如何延续到次级区块；不搬用太空主题。 |
| [One Page Love · Art & History Museum](https://onepagelove.com/art-history-museum) | 长页结构参考：细边框、首屏下滚提示和开馆信息分区，借它组织首页章节。 |
| [Oil UI · 封面盲借](https://ui.oiloil.org/works/blindbook-neon/) | 题材参考。看如何用书封、章节和借阅元素展示书单；不沿用其霓虹配色。 |
| [Refero · 登录页面参考](https://refero.design/) | 用于比较登录页面信息层级；本项目使用左侧藏书票、右侧表单。 |

按 Vesper 案例页的 Prompt 核对了电钴蓝与白的调色板、铜版蚀刻、首屏留白和三个竖版入口的构成。使用 Rijksmuseum 馆藏《Bibliotheek in de Villa Adriana te Tivoli》再套色和裁切，未复制 Vesper 演示源码。

登录页左侧使用用户提供的蓝色雕塑蚀刻图；裁去部分留白后，以 WebP 静态资源随前端部署，不依赖图片外链。

### 首页滚动动效与内容

| 案例 | 采用的部分 |
| --- | --- |
| [Motion Examples · Parallax](https://motion.dev/examples/js-parallax) | 版画作为独立图层，与正文产生轻微速度差。首屏只移动版画，位移最多 56px。 |
| [Scroll-driven Animations · Image Reveal](https://scroll-driven-animations.style/demos/image-reveal/css/) | 在内容进入视口时引入视觉变化。首页用 14px 上移和淡入，牌卡分次出现并只播放一次。 |
| [GSAP ScrollTrigger · batch()](https://gsap.com/docs/v3/Plugins/ScrollTrigger/static.batch()/) | 同组卡片以短间隔出现。本站使用浏览器自带的 IntersectionObserver、requestAnimationFrame 和 CSS，无需引入动效库。 |

首屏、服务入口、馆藏精选、公告、收尾保留自然滚动。动效只在桌面宽度且未选择减少动态效果时启用；公告直接显示。精选从「计算机与技术」选出 Java、Python、C 和网络各一本，登录后查询可借库存；荐书示例打开表单时预填，自行确认后提交。
