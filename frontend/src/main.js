import { createApp, nextTick } from "vue";
import { createRouter, createWebHistory } from "vue-router";
import App from "./App.vue";
import { initializeSession, roleHome, safeNext, session } from "./api";
import { brandDescription, brandName } from "./brand";
import Home from "./views/Home.vue";
import Auth from "./views/Auth.vue";
import Reader from "./views/Reader.vue";
import "./library.css";

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: "/", component: Home, meta: { title: "首页", public: true, wide: true } },
    { path: "/login", component: Auth, meta: { title: "读者登录", public: true, wide: true } },
    { path: "/catalog", name: "catalog", component: () => import("./views/Catalog.vue"), meta: { title: "馆藏检索", wide: true } },
    { path: "/catalog/:id(\\d+)", component: Reader, meta: { title: "馆藏检索", view: "catalog" } },
    { path: "/recommendations", name: "recommendations", component: () => import("./views/Recommendations.vue"), meta: { title: "智能荐书", wide: true } },
    { path: "/loan-analysis", component: () => import("./views/LoanAnalysis.vue"), meta: { title: "借阅分析", wide: true } },
    { path: "/daily-picks", component: Reader, meta: { title: "今日推荐", view: "daily-picks", wide: true } },
    { path: "/announcements/:id(\\d+)?", component: Reader, meta: { title: "公告", view: "announcements", wide: true } },
    { path: "/loans", component: Reader, meta: { title: "我的借阅", view: "loans", role: "STUDENT" } },
    { path: "/profile", component: Auth, meta: { title: "个人中心" } },
    { path: "/librarian", component: () => import("./views/Desk.vue"), meta: { title: "馆员工作台", role: "LIBRARIAN" } },
    { path: "/admin", component: () => import("./views/Desk.vue"), meta: { title: "系统后台", role: "ADMIN" } },
    { path: "/:pathMatch(.*)*", redirect: "/" },
  ],
  scrollBehavior(to, from, saved) {
    if (saved || to.hash) return saved || { el: to.hash };
    if (to.name === "catalog" && from.name === "catalog" && to.query.page && to.query.page !== from.query.page) {
      const results = document.querySelector("#catalog-results");
      if (results) return { el: results, top: parseFloat(getComputedStyle(results).scrollMarginTop) || 0 };
    }
    return { top: 0 };
  },
});

router.beforeEach(async to => {
  if (to.path !== "/") await initializeSession();
  if (!to.meta.public && !session.account) return { path: "/login", query: { next: to.fullPath }, replace: true };
  if (to.path === "/login" && session.account) return safeNext(to.query.next) || roleHome[session.account.role][0];
  if (to.meta.role && to.meta.role !== session.account?.role) return roleHome[session.account.role][0];
});

router.afterEach(async (to, from, failure) => {
  if (failure) return;
  document.title = to.path === "/" ? `${brandName} · ${brandDescription}` : `${to.meta.title} · ${brandName}`;
  document.body.classList.toggle("home", to.path === "/");
  const catalogFilterChange = to.name === "catalog" && from.name === "catalog" && !to.query.page;
  if (from.matched.length && to.fullPath !== from.fullPath && !to.hash && !catalogFilterChange) {
    await nextTick();
    document.querySelector("main")?.focus({ preventScroll: true });
  }
});

createApp(App).use(router).mount("#app");
void initializeSession();
