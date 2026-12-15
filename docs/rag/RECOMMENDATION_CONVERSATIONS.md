# 智能荐书对话

桌面端保留图书馆的钴蓝和宋体标题。左栏是新建对话和账号自己的历史，右栏按时间展示问题、助手答复、馆藏卡片和基于本轮结果的方向按钮，底部保留分类与可借筛选。新对话在第一轮成功时保存，标题取首问。图书页通过会话和轮次定位原消息，刷新或重新登录后也可查看历史。

Flyway V5 增加 `recommendation_conversation` 和 `recommendation_message`。每轮两行消息一起提交，记录当时的检索结果和依据；读历史时批量查当前馆藏补齐在架状态和库存，历史书目下架后保留书名但禁用跳转。数据库查询由登录账号限定范围，删除会话级联删除消息。模型请求在写入事务之外，提交时检查客户端看到的最新轮次，并用请求 UUID 识别重试。

- `GET /api/recommendations/conversations?page=0`：按最近更新时间返回历史。
- `GET /api/recommendations/conversations/{id}?before=26`：按轮次游标读取更早的对话，省略 `before` 读取最近 25 轮。
- `POST /api/recommendations/conversations/{id}/turns`：提交 `requestId`、`expectedTurn`、`query`，以及可选的 `categoryId`、`availableOnly`、`refinement`。新会话由前端生成 UUID，第一轮使用 `expectedTurn: 0`。
- `DELETE /api/recommendations/conversations/{id}`：删除本人会话。

对话入口复用原来的荐书服务，旧的单轮接口仍可用于评测。方向按钮只接受上一轮真正返回过的选项。独立问题、书名和显式更换主题可以直接检索；「更进阶一点」等固定说法直接补全。允许 Chat 的模式下，其他可能需要前文的短句只向已配置的 Chat 服务发送上一条有效检索需求、少量方向名和当前问题。Chat 无法判断或失败时用原句查找；回复文案和推荐书卡由检索结果决定。历史读取不调用 Chat、向量或重建索引。

输入区的「Chat 补搜」和「仅用 Chat」互斥。新对话在 Chat 已配置时默认开启补搜；两项都关闭时仅使用向量检索，追问只走固定规则。「仅用 Chat」从符合分类和库存筛选的在架馆藏按文字筛出最多 18 本，再让已配置的 Chat 选最多 3 个书目 ID。这个模式不读取向量索引、不调用向量模型；后端核对候选范围、书目版本与当前库存。书名明确时，各模式仍可直接查馆藏。Chat 选书失败时提示重试，避免悄悄改用向量。

`GET /api/recommendations/options` 返回 Chat 是否已配置。提交一轮时可传 `mode: "VECTOR_ONLY" | "CHAT_ASSISTED" | "CHAT_ONLY"`，历史保留每轮模式；省略时沿用原有服务行为。Chat 选书的请求超时默认 20 秒，可用 `LIBRARY_CHAT_SELECTION_TIMEOUT_SECONDS` 调整。
