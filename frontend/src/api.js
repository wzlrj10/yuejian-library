import { reactive } from "vue";

const messages = {
  AUTH_REQUIRED: "请先登录。", INVALID_CREDENTIALS: "账号或密码不正确，也可能是账号已停用。",
  ALREADY_AUTHENTICATED: "请先退出当前账号。",
  ACCESS_DENIED: "你没有此操作的权限。", INVALID_INPUT: "请检查输入内容和格式。",
  CSRF_INVALID: "安全令牌已失效，本次操作未提交。请重新确认。",
  DUPLICATE: "该记录已存在，请检查输入。", NOT_FOUND: "未找到该记录。",
  RAG_NOT_AVAILABLE: "智能荐书暂未开放。", ACCOUNT_HAS_OPEN_LOANS: "该学生还有未归还的图书，暂不能变更角色。",
  RAG_INDEX_NOT_READY: "馆藏索引正在准备，请稍后再试。",
  RAG_MODEL_UNAVAILABLE: "语义检索暂时不可用，请稍后再试。",
  RAG_GENERATION_UNAVAILABLE: "推荐理由暂时无法生成，请稍后再试。",
  RAG_CHAT_UNAVAILABLE: "Chat 暂时无法选书。可以重试，或关闭「仅用 Chat」后再发送。",
  RAG_RATE_LIMIT: "荐书请求太频繁，请稍等片刻再试。",
  RAG_USE_ISBN_SEARCH: "请到馆藏检索用 ISBN 查找指定图书。",
  RAG_PRIVATE_INPUT: "请移除学号、联系方式或密码后再提交。",
  RAG_USE_LOANS: "请在馆藏详情借阅，或前往「我的借阅」归还和查询。",
  RAG_BOOK_INELIGIBLE: "只有已上架且有简介或目录摘要的图书可以建立索引。",
  RAG_INDEX_QUEUE_FULL: "索引队列已满，请稍后重试。",
  CONVERSATION_BUSY: "这段对话还有一个问题正在处理，请稍候重试。",
  CONVERSATION_CHANGED: "这段对话已在其他页面更新。已尝试刷新，请确认后重新发送。",
  CONVERSATION_REQUEST_REUSED: "发送内容已改变，请重新发送。",
  CATEGORY_IN_USE: "还有图书使用此分类，暂不能删除。", STOCK_BELOW_BORROWED: "总册数不能少于在借册数。",
  ALREADY_BORROWED: "该学生还有同一本书未归还。", NO_STOCK: "当前没有可借册数。", HAS_OVERDUE: "请先归还逾期图书。",
  LOAN_LIMIT: "该学生已达到借阅上限。", STUDENT_INELIGIBLE: "请选择已启用的学生账号。",
  BOOK_ARCHIVED: "这本书已下架。", REGISTRATION_DISABLED: "当前不开放自助注册。",
  REQUEST_ID_REUSED: "借出确认已被使用，请关闭后重新发起。", ADMIN_PROTECTED: "不能修改超级管理员。",
  CURRENT_PASSWORD_INCORRECT: "原密码不正确。", PASSWORD_TOO_LONG: "密码超过 72 字节，请缩短后重试。",
};

let initial;
export const session = reactive({ account: null, registration: false, notice: "" });
export const navigation = [
  ["/catalog", "馆藏检索", "CATALOG"], ["/recommendations", "智能荐书", "SMART_RECOMMENDATIONS"],
  ["/loan-analysis", "借阅分析", "LOAN_ANALYSIS"],
  ["/daily-picks", "今日推荐", "DAILY_PICKS"], ["/announcements", "公告", "ANNOUNCEMENTS"],
];
export const roleHome = { STUDENT: ["/loans", "我的借阅"], LIBRARIAN: ["/librarian", "馆员工作台"], ADMIN: ["/admin", "系统后台"] };
export const roleNames = { STUDENT: "学生", LIBRARIAN: "馆员", ADMIN: "超级管理员" };

export async function api(path, { method = "GET", body } = {}) {
  const headers = { Accept: "application/json" };
  if (!["GET", "HEAD"].includes(method)) {
    const token = await api("/api/auth/csrf");
    headers[token.headerName] = token.token;
    if (body instanceof URLSearchParams) headers["Content-Type"] = "application/x-www-form-urlencoded";
    else if (body !== undefined) headers["Content-Type"] = "application/json";
  }
  let res;
  try {
    res = await fetch(path, { method, headers, body: body instanceof URLSearchParams ? body : JSON.stringify(body) });
  } catch {
    throw new Error("无法连接服务，请稍后重试。");
  }
  if (!res.ok) {
    const failure = await res.json().catch(() => ({}));
    throw Object.assign(new Error(messages[failure.code] || (res.status === 404 ? messages.NOT_FOUND : "请求未完成，请稍后重试。")), {
      status: res.status, code: failure.code,
    });
  }
  return res.status === 204 ? null : res.json();
}

export function initializeSession() {
  return initial ??= Promise.all([
    api("/api/auth/me").catch(() => null), api("/api/auth/options").catch(() => ({})),
  ]).then(([account, options]) => {
    session.account = account;
    session.registration = Boolean(options.registrationEnabled);
  });
}

export function setAccount(account) {
  session.account = account;
}

export function destination(path) {
  return navigation.find(([url]) => path === url || path.startsWith(`${url}/`));
}

export function safeNext(target) {
  if (typeof target !== "string" || !target.startsWith("/") || target.startsWith("//") || /[\\\u0000-\u001f]/.test(target)) return "";
  const url = new URL(target, location.origin);
  return url.origin === location.origin && (destination(url.pathname) || url.pathname === "/profile"
    || Object.values(roleHome).some(([path]) => path === url.pathname)) ? url.pathname + url.search : "";
}

export const stamp = (value) => value ? new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit",
}).format(new Date(value)) : "待发布";

export function coverPath(book) {
  if (!book.coverPath) return "";
  try {
    const url = new URL(book.coverPath, location.origin);
    if (url.origin === location.origin && url.pathname.startsWith("/assets/")) return url.pathname;
  } catch { /* Use the bookplate. */ }
  return "";
}

export function confirmedPassword({ newPassword, confirmPassword }) {
  if (newPassword !== confirmPassword) throw new Error("两次输入的新密码不一致。");
  if (new TextEncoder().encode(newPassword).length > 72) throw new Error(messages.PASSWORD_TOO_LONG);
  return newPassword;
}

export function queryString(query) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) if (typeof value === "string" && value) params.set(key, value);
  return params.toString();
}
