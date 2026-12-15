import { api, confirmedPassword, queryString, stamp } from "./api";

const labels = {
  STUDENT: "学生", LIBRARIAN: "馆员", ADMIN: "超级管理员", ENABLED: "启用", DISABLED: "停用",
  ACTIVE: "上架", ARCHIVED: "下架", BORROWED: "在借", OVERDUE: "逾期", RETURNED: "归还",
  ACCOUNT_CREATED: "创建账号", ACCOUNT_CHANGED: "变更账号", BOOK_CREATED: "新增馆藏", BOOK_UPDATED: "更新馆藏",
  PASSWORD_CHANGED: "修改本人密码", PASSWORD_RESET: "管理员重置密码",
  CATEGORY_CREATED: "新增分类", CATEGORY_UPDATED: "更新分类", CATEGORY_DELETED: "删除分类",
  PICK_SAVED: "更新推荐", PICK_REMOVED: "移除推荐", ANNOUNCEMENT_CREATED: "新增公告", ANNOUNCEMENT_UPDATED: "更新公告",
  ANNOUNCEMENT_PUBLISHED: "发布公告", ANNOUNCEMENT_WITHDRAWN: "撤回公告", CHECKOUT: "借出", RETURN: "归还",
};
const endpoint = "/api/librarian";
const choices = (...values) => values.map(key => [key, labels[key]]);
const indexStates = {
  ELIGIBLE: "尚未建立索引", QUEUED: "排队或处理中", READY: "索引已就绪", STALE: "馆藏资料已更新",
  FAILED: "索引更新失败", INELIGIBLE: "须上架并提供简介或目录摘要",
};
const indexFailures = {
  RAG_MODEL_UNAVAILABLE: "向量服务暂时不可用。",
  RAG_BOOK_CHANGED: "索引期间馆藏资料有更新。",
  RAG_INDEX_FAILED: "馆藏索引无法写入。",
};
const field = (name, label, attrs = {}, type = "text") => ({ name, label, attrs, type, wide: type === "textarea" });
const input = (name, label, maxlength, required = true) => field(name, label, { maxlength, required });
const number = (name, label, min = 0) => field(name, label, { min, required: true, step: 1 }, "number");
const area = (name, label, maxlength, required = false) => field(name, label, { maxlength, required }, "textarea");
const pick = (name, label, options) => ({ name, label, options });
const password = (name, label) => field(name, label, {}, "password");
const mutate = (url, method, body) => api(url, { method, body });
const dialog = (title, fields, defaults, save, options = {}) => ({ title, fields, defaults, save, ...options });
const confirm = (title, text, save, options = {}) => dialog(title, [], {}, save, { ...options, text });
const action = (label, model, icon) => ({ label, model, icon });
const row = (id, cells, actions) => ({ id, cells, actions });
const table = (columns, rows, actions = false, empty) => ({ columns: actions ? [...columns, "操作"] : columns, rows, actions, empty });
export const loanStates = choices("BORROWED", "OVERDUE", "RETURNED");
const today = () => new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai", dateStyle: "short" }).format(new Date());
export const adminTabs = [["users", "账号"], ["audit", "审计"], ["picks", "今日推荐"]];
export const librarianTabs = [["books", "馆藏"], ["categories", "分类"], ["loans", "柜台借还"], ["picks", "今日推荐"], ["notices", "公告"]];

async function indexDialog(book) {
  const url = endpoint + "/books/" + book.id;
  const { state, failureCode } = await api(url + "/index-status");
  const text = "《" + book.title + "》 · " + indexStates[state] + (failureCode ? "。" + indexFailures[failureCode] : "");
  const queue = ["ELIGIBLE", "STALE", "FAILED"].includes(state) ? () => mutate(url + "/reindex", "POST") : null;
  return dialog("荐书索引", [], {}, queue, { text, submit: "更新索引", message: result =>
    result.state === "READY" ? "索引已就绪。" : "已加入索引队列，可重新打开查看状态。" });
}

export async function loadDesk(tab, query, admin = false) {
  const { tab: _, date, ...filters } = query;
  const suffix = queryString(filters);
  if (tab === "users") {
    const page = await api(`/api/admin/users?${suffix}`);
    const create = dialog("创建账号", [
      field("loginName", "账号", { required: true, pattern: "[A-Za-z0-9._\\-]{3,40}", maxlength: 40 }),
      input("displayName", "姓名", 80), password("password", "初始密码"), pick("role", "角色", choices("STUDENT", "LIBRARIAN")),
    ], {}, values => mutate("/api/admin/users", "POST", values));
    return { page, search: "账号或姓名", actions: [action("创建账号", create)], table: table(["账号", "姓名", "角色", "状态"],
      page.items.map(u => row(u.id, [u.loginName, u.displayName, labels[u.role], labels[u.status]], u.role === "ADMIN" ? [] : [
        action("编辑", dialog("修改账号", [pick("role", "角色", choices("STUDENT", "LIBRARIAN")),
          pick("status", "状态", choices("ENABLED", "DISABLED"))], u, values => mutate(`/api/admin/users/${u.id}`, "PATCH", values),
        { text: u.displayName })),
        action("重置密码", dialog("重置密码", [password("newPassword", "新密码"), password("confirmPassword", "确认新密码")], {},
          values => mutate(`/api/admin/users/${u.id}/password`, "PUT", { newPassword: confirmedPassword(values) }),
          { text: `${u.displayName}（${u.loginName}）：原密码和已有登录会话将失效。`, submit: "确认重置", message: `已重置 ${u.loginName} 的密码。` })),
      ])), true) };
  }
  if (tab === "audit") {
    const page = await api(`/api/admin/audit-logs?${suffix}`);
    return { page, table: table(["时间", "操作", "操作人 ID", "对象 ID", "详情"], page.items.map(a =>
      row(a.id, [stamp(a.createdAt), labels[a.action] || a.action, a.actorId, `${a.targetType} / ${a.targetId}`, a.detail]))) };
  }
  if (tab === "books") {
    const [page, categories] = await Promise.all([api(`${endpoint}/books?${suffix}`), api("/api/categories")]);
    const fields = [input("title", "书名", 200), input("author", "作者", 140),
      pick("categoryId", "分类", [["", "选择分类"], ...categories.map(c => [c.id, c.name])]), input("isbn", "ISBN", 30, false),
      input("shelfLocation", "索书位置", 80), number("stockTotal", "总册数"),
      pick("status", "状态", choices("ACTIVE", "ARCHIVED")), input("coverPath", "封面路径", 500, false),
      area("summary", "简介", 4000), area("tocSummary", "目录摘要", 4000)];
    const save = id => values => mutate(`${endpoint}/books${id ? `/${id}` : ""}`, id ? "PUT" : "POST",
      { ...values, categoryId: Number(values.categoryId), stockTotal: Number(values.stockTotal) });
    const create = dialog("新增图书", fields, { stockTotal: 1, status: "ACTIVE" }, save(null),
      { submit: "添加图书", message: b => `已添加《${b.title}》（图书 ID：${b.id}）。` });
    return { title: "馆藏管理", page, needsCategory: !categories.length, search: categories.length ? "按书名、作者或 ISBN 查找" : "",
      actions: categories.length ? [action("新增图书", create, "book-open")] : [],
      table: table(["图书 ID", "书名", "作者", "位置", "可借 / 总数", "状态"], page.items.map(b => row(b.id,
        [b.id, b.title, b.author, b.shelfLocation, `${b.stockAvailable} / ${b.stockTotal}`, labels[b.status]],
        [action("编辑", dialog("编辑馆藏", fields, b, save(b.id))),
          action("荐书索引", () => indexDialog(b))])), true, categories.length ? undefined : "暂无图书分类。") };
  }
  if (tab === "categories") {
    const data = await api("/api/categories");
    const fields = [input("name", "分类名", 60), number("sortOrder", "排序")];
    const save = id => v => mutate(`${endpoint}/categories${id ? `/${id}` : ""}`, id ? "PUT" : "POST",
      { name: v.name, sortOrder: Number(v.sortOrder) });
    return { actions: [action("新增分类", dialog("新增分类", fields, { sortOrder: 0 }, save(null)))],
      table: table(["分类", "排序"], data.map(c => row(c.id, [c.name, c.sortOrder], [
        action("编辑", dialog("修改分类", fields, c, save(c.id))),
        action("删除", confirm("删除分类", `确定删除「${c.name}」？`, () => mutate(`${endpoint}/categories/${c.id}`, "DELETE"))),
      ])), true) };
  }
  if (tab === "loans") {
    const page = await api(`${endpoint}/loans?${suffix}`);
    const create = () => {
      const checkoutRequestId = crypto.randomUUID();
      return dialog("办理借出", [number("studentId", "学生 ID", 1), number("bookId", "图书 ID", 1)], {}, v =>
        mutate(`${endpoint}/loans`, "POST", { studentId: Number(v.studentId), bookId: Number(v.bookId), checkoutRequestId }));
    };
    const lookup = (title, placeholder, kind, columns, cells) => dialog(title, [input("q", placeholder, 200)], {},
      async v => table(columns, (await api(`${endpoint}/${kind}?${new URLSearchParams({ q: v.q, size: "10" })}`)).items
        .map(item => row(item.id, cells(item)))), { lookup: true, submit: "查询" });
    return { page, search: "按学号或书名查找", filterState: true, actions: [
      action("办理借出", create),
      action("查找学生 ID", lookup("查找学生 ID", "学号或姓名", "students", ["学生 ID", "学号", "姓名", "状态"],
        u => [u.id, u.loginName, u.displayName, labels[u.status]])),
      action("查找图书 ID", lookup("查找图书 ID", "书名、作者或 ISBN", "books", ["图书 ID", "书名", "索书位置", "可借册数", "状态"],
        b => [b.id, b.title, b.shelfLocation, b.stockAvailable, labels[b.status]])),
    ], table: table(["图书", "学生", "应还日期", "状态"], page.items.map(l => row(l.id,
      [l.bookTitle, l.studentName, stamp(l.dueAt), labels[l.state]], l.state === "RETURNED" ? [] : [
        action("归还", confirm("确认归还", `已收到「${l.bookTitle}」的实体书？`, () => mutate(`${endpoint}/loans/${l.id}/return`, "POST"))),
      ])), true) };
  }
  if (tab === "picks") {
    const day = /^\d{4}-\d{2}-\d{2}$/.test(date || "") ? date : today();
    const url = (admin ? "/api/admin" : endpoint) + "/daily-picks/" + day;
    const data = await api(url);
    const fields = [number("bookId", "图书 ID", 1), number("sortOrder", "展示顺序"), area("note", "推荐语", 240, true)];
    const save = values => mutate(`${url}/${Number(values.bookId)}`, "PUT",
      { note: values.note, sortOrder: Number(values.sortOrder) });
    return { day, actions: [action("添加推荐", dialog("添加推荐", fields, { sortOrder: 0 }, save))],
      table: table(["书名", "推荐语", "排序"], data.map(p => row(p.bookId, [p.title, p.note, p.sortOrder], [
        action("编辑", dialog("编辑推荐", fields.slice(1), p, v => save({ ...v, bookId: p.bookId }))),
        action("移除", confirm("移除推荐", `确定从当天书单移除「${p.title}」？`,
          () => mutate(`${url}/${p.bookId}`, "DELETE"))),
      ])), true, "当天没有手动书单。") };
  }
  const notices = `${endpoint}/announcements`;
  const page = await api(`${notices}?${suffix}`);
  const fields = [{ ...input("title", "标题", 140), wide: true }, area("body", "正文", 6000, true)];
  const create = dialog("新建公告", fields, {}, v => mutate(notices, "POST", { ...v, published: v.published === "true" }),
    { submit: "立即发布", alternate: "保存草稿", message: a => a.publishedAt ? `已发布「${a.title}」。` : `已保存「${a.title}」的草稿。` });
  return { title: "公告管理", page, actions: [action("新建公告", create)], table: table(["标题", "状态", "最近更新"], page.items.map(a => {
    const url = `${notices}/${a.id}`;
    const published = !a.publishedAt;
    const label = published ? "发布" : "撤回";
    return row(a.id, [a.title, a.publishedAt ? "已发布" : "草稿", stamp(a.updatedAt)], [
      action("编辑", dialog("编辑公告", fields, a, v => mutate(url, "PUT", v), { message: "公告已更新。" })),
      action(label, confirm(`${label}公告`, published ? `「${a.title}」发布后，读者即可查看。` : `「${a.title}」将从读者公告中撤下，正文保留为草稿。`,
        () => mutate(url, "PATCH", { published }), { submit: `确认${label}`, message: `公告已${label}。` })),
    ]);
  }), true, "暂无公告。") };
}
