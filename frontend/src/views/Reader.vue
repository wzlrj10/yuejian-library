<script setup>
import { nextTick, onUnmounted, ref, shallowRef } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, coverPath, queryString, session, setAccount, stamp } from "../api";
import { brandName } from "../brand";
import BookBorrow from "../components/BookBorrow.vue";
import BookTiles from "../components/BookTiles.vue";
import DeskDialog from "../components/DeskDialog.vue";
import Icon from "../components/Icon.vue";
import LibraryBanner from "../components/LibraryBanner.vue";
import Pager from "../components/Pager.vue";
import { conversationId } from "../recommendationHistory";

const route = useRoute();
const router = useRouter();
const { fullPath, query } = route;
const view = route.meta.view;
const id = route.params.id;
const dailyPicks = view === "daily-picks";
const bulletin = view === "announcements";
const fromRecommendations = view === "catalog" && query.from === "recommendations";
const previousPath = window.history.state?.back;
const chat = conversationId(query.chat);
const turn = typeof query.turn === "string" && /^[1-9]\d{0,9}$/.test(query.turn) ? query.turn : null;
const previous = typeof previousPath === "string" && /^\/recommendations(?:[?#]|$)/.test(previousPath)
  ? router.resolve(previousPath) : null;
const canReturnToSearch = fromRecommendations && previous && conversationId(previous.query.chat) === chat;
const recommendationsUrl = canReturnToSearch ? previousPath
  : { path: "/recommendations", query: chat ? { chat, ...(turn ? { turn } : {}) } : {} };
const states = { BORROWED: "在借", OVERDUE: "已逾期", RETURNED: "已归还" };
const pickLabels = { MANUAL: "馆员书单", POPULAR: "近期借阅热门", DISCOVERY: "馆藏精选" };
const error = ref("");
const loading = ref(true);
const data = ref(null);
const related = ref([]);
const category = ref(null);
const coverFailed = ref(false);
const returnDialog = shallowRef(null);
const returnNotice = ref("");
const returnStatus = ref(null);
let current = true;
let loansRefresh = 0;
onUnmounted(() => { current = false; });

function returnToRecommendations(event, navigate) {
  if (!canReturnToSearch || event.defaultPrevented || event.button !== 0
    || event.metaKey || event.altKey || event.ctrlKey || event.shiftKey) return navigate(event);
  event.preventDefault();
  router.back();
}

async function load() {
  try {
    const params = queryString(query);
    if (view === "catalog") {
      const [bookData, categoryData] = await Promise.all([api(`/api/books/${id}`), api("/api/categories")]);
      data.value = bookData;
      category.value = categoryData.find(entry => entry.id === bookData.categoryId);
      const books = await api(`/api/books?categoryId=${bookData.categoryId}&size=4`);
      related.value = books.items.filter(book => book.id !== bookData.id).slice(0, 3);
    } else if (view === "daily-picks") data.value = await api("/api/daily-picks");
    else if (view === "announcements") data.value = await api(id ? `/api/announcements/${id}` : `/api/announcements?${params}`);
    else if (view === "loans") data.value = await api(`/api/me/loans?${params}`);
  } catch (failure) {
    if (current && failure.status === 401) {
      setAccount(null);
      return router.replace({ path: "/login", query: { next: fullPath } });
    }
    error.value = failure.message;
  } finally {
    loading.value = false;
  }
}
async function refreshHoldings() {
  try {
    const book = await api("/api/books/" + id);
    if (current) data.value = book;
  } catch (failure) {
    if (current && failure.status === 404) data.value = { ...data.value, stockAvailable: 0 };
  }
}

function confirmReturn(loan) {
  returnDialog.value = {
    title: "确认还书",
    text: "确认已归还《" + loan.bookTitle + "》的实体书？确认后将结束本次借阅。",
    fields: [],
    submit: "确认还书",
    async save() {
      try {
        return await api("/api/me/loans/" + loan.id + "/return", { method: "POST" });
      } catch (failure) {
        if (current && failure.status === 401) {
          setAccount(null);
          void router.replace({ path: "/login", query: { next: fullPath } });
        }
        throw failure;
      }
    },
  };
}

async function returned(_, loan) {
  if (!current) return;
  const refresh = ++loansRefresh;
  returnNotice.value = "已归还《" + loan.bookTitle + "》。";
  data.value = { ...data.value, items: query.state
    ? data.value.items.filter(item => item.id !== loan.id)
    : data.value.items.map(item => item.id === loan.id ? loan : item) };
  await nextTick();
  returnStatus.value?.focus();
  try {
    const page = await api("/api/me/loans?" + queryString(query));
    if (current && refresh === loansRefresh) data.value = page;
  } catch { /* Keep the returned state if the page refresh fails. */ }
}
void load();
</script>

<template>
  <nav v-if="view === 'catalog'" class="book-crumb" aria-label="当前位置">
    <RouterLink v-if="fromRecommendations" :to="recommendationsUrl" custom v-slot="{ href, navigate }">
      <a :href="href" @click="returnToRecommendations($event, navigate)"><Icon name="arrow-left" />返回智能荐书</a>
    </RouterLink>
    <RouterLink v-else to="/catalog"><Icon name="arrow-left" />返回馆藏</RouterLink>
    <RouterLink v-if="category" :to="{ path: '/catalog', query: { categoryId: category.id } }">{{ category.name }}</RouterLink>
  </nav>
  <template v-if="dailyPicks || bulletin">
    <LibraryBanner v-if="dailyPicks" title="今日推荐" folio="From the Library Desk" plate="picks">
      {{ stamp(Date.now()) }}
    </LibraryBanner>
    <LibraryBanner v-else :title="id && data ? data.title : '馆内公告'" folio="Library Bulletin" plate="bulletin" :class="{ 'article-banner': id }">
      <time v-if="id && data" :datetime="data.publishedAt">{{ stamp(data.publishedAt) }}</time>
    </LibraryBanner>

    <div class="reader-band" :class="{ 'article-band': bulletin && id }">
      <div class="wrap reader-content" :aria-busy="loading">
        <RouterLink v-if="bulletin && id" class="back" to="/announcements"><Icon name="arrow-left" />返回公告</RouterLink>
        <p v-if="loading" class="status-text" role="status">正在读取…</p>
        <p v-else-if="error" class="notice" role="alert">{{ error }}</p>
        <template v-else-if="dailyPicks">
          <div class="library-section-head">
            <h2>{{ pickLabels[data[0]?.source] || '推荐书目' }}</h2>
            <p v-if="data.length" class="meta">{{ data.length }} 本</p>
            <RouterLink class="back section-link" to="/catalog">浏览馆藏<Icon name="arrow-up-right" /></RouterLink>
          </div>
          <BookTiles v-if="data.length" :items="data" heading="h3" shelf />
          <p v-else class="placeholder">今天暂无推荐书目。</p>
        </template>
        <article v-else-if="id" class="notice-article prose">{{ data.body }}</article>
        <template v-else>
          <div class="library-section-head"><h2>公告列表</h2><p class="meta">共 {{ data.totalItems }} 则</p></div>
          <ul v-if="data.items.length" class="index-list bulletin-list">
            <li v-for="notice in data.items" :key="notice.id">
              <RouterLink :to="`/announcements/${notice.id}`" :aria-labelledby="`announcement-${notice.id} published-${notice.id}`">
                <time :id="`published-${notice.id}`" :datetime="notice.publishedAt">{{ stamp(notice.publishedAt) }}</time>
                <div class="bulletin-summary">
                  <h3 :id="`announcement-${notice.id}`">{{ notice.title }}</h3>
                  <p v-if="notice.body" class="meta">{{ notice.body }}</p>
                </div>
                <Icon name="arrow-up-right" />
              </RouterLink>
            </li>
          </ul>
          <p v-else class="placeholder">暂无公告。</p>
          <Pager :data="data" />
        </template>
      </div>
    </div>
  </template>
  <p v-else-if="loading" class="status-text" role="status">正在读取…</p>
  <template v-else-if="error">
    <div class="page-head"><h1>暂无法显示</h1></div>
    <p class="placeholder">{{ error }}</p><div class="actions"><RouterLink class="btn primary" to="/">返回首页<Icon name="arrow-up-right" /></RouterLink></div>
  </template>
  <template v-else-if="view === 'catalog'">
    <article class="book-detail">
      <figure class="detail-cover" :class="{ bookplate: !coverPath(data) || coverFailed }">
        <img v-if="coverPath(data) && !coverFailed" :src="coverPath(data)" :alt="`${data.title} 封面`" @error="coverFailed = true">
        <template v-else><img src="/assets/plate-catalog.webp" alt="" width="680" height="480"><figcaption class="folio">{{ brandName }} / 馆藏书签</figcaption></template>
      </figure>
      <div class="book-notes"><p class="folio">Library Catalogue</p><h1>{{ data.title }}</h1>
        <p class="book-author">{{ data.author }}</p><p v-if="data.isbn" class="meta">ISBN {{ data.isbn }}</p>
        <section class="book-copy"><h2>内容简介</h2><p class="prose">{{ data.summary || "暂无简介。" }}</p></section>
        <section v-if="data.tocSummary" class="book-copy"><h2>目录摘要</h2><p class="prose">{{ data.tocSummary }}</p></section>
      </div>
      <aside class="book-holdings" aria-labelledby="holdings-title"><h2 id="holdings-title">馆藏与借阅</h2>
        <dl><div><dt>索书位置</dt><dd class="shelf-code">{{ data.shelfLocation }}</dd></div>
          <div><dt>借阅状态</dt><dd class="availability" :class="{ empty: !data.stockAvailable }">{{ data.stockAvailable ? `可借 ${data.stockAvailable} 册` : "暂无可借" }}</dd></div>
          <div><dt>馆藏总数</dt><dd>{{ data.stockTotal }} 册</dd></div>
        </dl>
        <BookBorrow v-if="session.account?.role === 'STUDENT'" :book="data" @refresh="refreshHoldings" />
      </aside>
    </article>
    <section v-if="related.length" class="related-books"><div class="desk-toolbar"><h2>同类馆藏</h2>
      <RouterLink class="back" :to="{ path: '/catalog', query: { categoryId: data.categoryId } }">查看全部<Icon name="arrow-up-right" /></RouterLink></div>
      <BookTiles :items="related" heading="h3" />
    </section>
  </template>
  <template v-else-if="view === 'loans'">
    <div class="page-head"><p class="folio">My Loans</p><h1>我的借阅</h1></div>
    <nav class="tool-line" aria-label="借阅状态"><RouterLink v-for="(label, state) in { '': '全部', ...states }" :key="state"
      class="btn" :class="(query.state || '') === state ? 'primary' : 'quiet'" :to="{ path: '/loans', query: state ? { state } : {} }">{{ label }}</RouterLink></nav>
    <p v-if="returnNotice" ref="returnStatus" class="desk-success" role="status" tabindex="-1">{{ returnNotice }}</p>
    <ul v-if="data.items.length" class="index-list"><li v-for="loan in data.items" :key="loan.id" class="index-row loan-row">
      <span :class="{ published: loan.state === 'RETURNED' }">{{ states[loan.state] }}</span><strong>{{ loan.bookTitle }}</strong>
      <time class="meta" :datetime="loan.returnedAt || loan.dueAt">{{ loan.returnedAt ? '归还' : '应还' }} {{ stamp(loan.returnedAt || loan.dueAt) }}</time>
      <button v-if="loan.state !== 'RETURNED'" type="button" class="btn quiet" :aria-label="'归还《' + loan.bookTitle + '》'" @click="confirmReturn(loan)">还书</button>
    </li></ul>
    <p v-else class="placeholder">暂无借阅记录。</p><Pager :data="data" />
    <DeskDialog v-if="returnDialog" :model="returnDialog" @closed="returnDialog = null" @saved="returned" />
  </template>
</template>

<style scoped>
.reader-band { background: var(--soft); }
.reader-band.article-band { background: var(--white); }
.reader-content { min-height: 43vh; padding-block: 20px 44px; }
.section-link { margin: 0 0 0 auto; }
.bulletin-list a { grid-template-columns: minmax(max-content, 8rem) minmax(0, 1fr) auto; padding: 14px 15px; }
.bulletin-list a:hover { background: var(--white); }
.bulletin-list a svg { color: var(--blue); }
.bulletin-summary h3 { font: 700 20px/1.4 var(--library-serif); overflow-wrap: anywhere; }
.bulletin-summary .meta { margin-top: 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.notice-article { max-width: 76ch; font-size: 17px; line-height: 1.9; border-top: 1px solid var(--line); padding-block: 18px 10px; }

@media (max-width: 680px) {
  .bulletin-list a { grid-template-columns: minmax(0, 1fr) auto; gap: 4px 12px; padding-inline: 8px; }
  .bulletin-list time { grid-column: 1 / -1; }
}
</style>
