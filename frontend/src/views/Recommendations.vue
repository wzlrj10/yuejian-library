<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, session, setAccount, stamp } from "../api";
import { recommendationExamples } from "../recommendationExamples";
import { conversationId, rememberConversationView, savedConversationView } from "../recommendationHistory";
import BookTiles from "../components/BookTiles.vue";
import DeskDialog from "../components/DeskDialog.vue";
import Icon from "../components/Icon.vue";

const endpoint = "/api/recommendations/conversations";
const route = useRoute();
const router = useRouter();
const accountId = session.account?.id;
const queryLimit = 300;
const active = ref(null);
const summary = ref(null);
const turns = ref([]);
const directions = ref([]);
const older = ref(false);
const earlierBusy = ref(false);
const history = ref([]);
const historyPage = ref(0);
const historyMore = ref(false);
const historyBusy = ref(false);
const historyError = ref("");
const roomBusy = ref(false);
const roomError = ref("");
const earlierError = ref("");
const draft = ref("");
const filters = reactive({ categoryId: null, availableOnly: false });
const categories = ref([]);
const categoryError = ref(false);
const chatAvailable = ref(false);
const optionsBusy = ref(true);
const optionsError = ref(false);
const selectedMode = ref(null);
const sendError = shallowRef(null);
const deleteDialog = shallowRef(null);
const pending = shallowRef(null);
const feed = ref(null);
const input = ref(null);
let retry = null;
let anchor = null;
const visit = ref(0);
let listVersion = 0;
let mounted = true;

const working = computed(() => mounted && session.account?.id === accountId);
const currentPending = computed(() => pending.value?.visit === visit.value ? pending.value : null);
const canSend = computed(() => Boolean(draft.value.trim()) && !pending.value && !roomBusy.value && !roomError.value && !optionsBusy.value);
const roomLabel = computed(() => summary.value?.title || "新对话");
const mode = computed(() => chatAvailable.value ? selectedMode.value ?? "CHAT_ASSISTED" : "VECTOR_ONLY");
const modeDisabled = computed(() => !!pending.value || roomBusy.value || !!roomError.value || optionsBusy.value || !chatAvailable.value);
const modeLabels = { VECTOR_ONLY: "仅向量", CHAT_ASSISTED: "向量 + Chat", CHAT_ONLY: "仅用 Chat" };
const modeHint = computed(() => optionsBusy.value ? "正在读取荐书设置…" : optionsError.value ? "暂时无法读取 Chat 设置，当前可用向量检索。"
  : !chatAvailable.value ? "Chat 未配置，当前使用向量检索。" : mode.value === "CHAT_ONLY" ? "根据在架馆藏选书，不调用向量检索。"
    : mode.value === "CHAT_ASSISTED" ? "向量检索，按需用 Chat 理解追问或补搜。" : "只用向量检索，保留基本追问规则。");
const links = {
  RAG_USE_LOANS: { path: "/loans", text: "我的借阅" },
  RAG_MODEL_UNAVAILABLE: { path: "/catalog", text: "馆藏检索" },
  RAG_INDEX_NOT_READY: { path: "/catalog", text: "馆藏检索" },
  RAG_NOT_AVAILABLE: { path: "/catalog", text: "馆藏检索" },
};
const errorLink = computed(() => {
  const code = sendError.value?.code;
  if (code === "RAG_USE_ISBN_SEARCH" && retry) {
    const q = retry.body.query.replace(/^ISBN(?:-1[03])?[\s:：]*/i, "").replace(/[\s-]/g, "");
    return { path: { path: "/catalog", query: { q, field: "ISBN", mode: "EXACT" } }, text: "按 ISBN 查找" };
  }
  if (code === "RAG_USE_LOANS" && session.account?.role !== "STUDENT") return null;
  return links[code];
});

function handleAuth(error) {
  if (error.status !== 401 || !working.value) return false;
  setAccount(null);
  void router.replace({ path: "/login", query: { next: route.fullPath } });
  return true;
}

function remember() {
  if (!visit.value || !working.value) return;
  rememberConversationView(active.value, { draft: draft.value, filters: { ...filters }, mode: selectedMode.value,
    scroll: feed.value?.scrollTop, anchor, retry });
}

function conversationRoute(id) {
  return { name: "recommendations", query: id ? { chat: id } : {} };
}

function detailLink(book, number) {
  return { path: `/catalog/${book.bookId}`, query: { from: "recommendations", chat: active.value, turn: number } };
}

function beforeBookClick(event, number) {
  if (event.target instanceof Element && event.target.closest("a")) anchor = number;
}

async function scrollToLatest() {
  await nextTick();
  if (feed.value) feed.value.scrollTop = feed.value.scrollHeight;
}

async function restorePosition(cached, target, explicit) {
  await nextTick();
  const pane = feed.value;
  if (!pane) return;
  const entry = target && pane.querySelector(`[data-turn="${target}"]`);
  if (explicit && entry) {
    pane.scrollTop += entry.getBoundingClientRect().top - pane.getBoundingClientRect().top - 16;
  } else if (cached?.scroll != null) {
    pane.scrollTop = cached.scroll;
  } else {
    pane.scrollTop = pane.scrollHeight;
  }
}

async function loadHistory(append = false) {
  if (append && (historyBusy.value || !historyMore.value)) return;
  const attempt = ++listVersion;
  const page = append ? historyPage.value + 1 : 0;
  historyBusy.value = true;
  historyError.value = "";
  try {
    const result = await api(`${endpoint}?page=${page}`);
    if (!working.value || attempt !== listVersion) return;
    const combined = append ? [...history.value, ...result.items] : result.items;
    history.value = [...new Map(combined.map(item => [item.id, item])).values()];
    historyPage.value = page;
    historyMore.value = result.hasNext;
  } catch (error) {
    if (working.value && attempt === listVersion && !handleAuth(error)) historyError.value = error.message;
  } finally {
    if (attempt === listVersion) historyBusy.value = false;
  }
}

async function loadCategories() {
  categoryError.value = false;
  try {
    categories.value = await api("/api/categories");
    if (filters.categoryId && !categories.value.some(category => category.id === filters.categoryId)) filters.categoryId = null;
  } catch (error) {
    if (!handleAuth(error)) categoryError.value = true;
  }
}

async function loadOptions() {
  optionsBusy.value = true;
  optionsError.value = false;
  try {
    const options = await api("/api/recommendations/options");
    chatAvailable.value = options.chatAvailable;
  } catch (error) {
    chatAvailable.value = false;
    if (!handleAuth(error)) optionsError.value = true;
  } finally {
    optionsBusy.value = false;
  }
}

function toggleMode(name, enabled) {
  selectedMode.value = enabled ? name : "VECTOR_ONLY";
  sendError.value = null;
}

async function openRoom(force = false, fresh = false) {
  const id = conversationId(route.query.chat);
  const example = recommendationExamples.find(({ id }) => id === route.query.example);
  const explicit = typeof route.query.turn === "string" && /^[1-9]\d{0,9}$/.test(route.query.turn);
  if (!fresh) remember();
  const selected = ++visit.value;
  active.value = id;
  const cached = fresh ? null : savedConversationView(id);
  const target = explicit ? Number(route.query.turn) : cached?.anchor;
  roomError.value = "";
  earlierError.value = "";
  earlierBusy.value = false;
  sendError.value = null;
  retry = cached?.retry ?? null;
  anchor = null;
  roomBusy.value = Boolean(id);
  if (!force) {
    summary.value = null;
    turns.value = [];
    directions.value = [];
    older.value = false;
    selectedMode.value = cached?.mode ?? null;
    draft.value = cached?.draft || (!id ? example?.query || "" : "");
    Object.assign(filters, { categoryId: null, availableOnly: false }, cached?.filters);
  }
  if (!id) return;
  try {
    const data = await api(`${endpoint}/${id}`);
    if (!working.value || selected !== visit.value) return;
    let loaded = data.turns;
    let hasOlder = data.hasOlder;
    while (target && hasOlder && loaded.length && target < loaded[0].number) {
      const page = await api(`${endpoint}/${id}?before=${loaded[0].number}`);
      if (!working.value || selected !== visit.value) return;
      loaded = [...page.turns, ...loaded];
      hasOlder = page.hasOlder;
    }
    summary.value = data.conversation;
    turns.value = loaded;
    directions.value = data.directions ?? [];
    older.value = hasOlder;
    if (!cached && loaded.length) {
      filters.categoryId = loaded.at(-1).categoryId;
      filters.availableOnly = loaded.at(-1).availableOnly;
      selectedMode.value = loaded.at(-1).mode ?? null;
    }
    if (categories.value.length && !categories.value.some(category => category.id === filters.categoryId)) filters.categoryId = null;
    roomBusy.value = false;
    await restorePosition(cached, target, explicit);
  } catch (error) {
    if (!working.value || selected !== visit.value || handleAuth(error)) return;
    roomError.value = error.status === 404 ? "找不到这段对话，可能已经删除。" : error.message;
  } finally {
    if (selected === visit.value) roomBusy.value = false;
  }
}

async function loadEarlier() {
  if (earlierBusy.value || !older.value || !turns.value.length || !active.value) return;
  const selected = visit.value;
  earlierBusy.value = true;
  earlierError.value = "";
  try {
    const data = await api(`${endpoint}/${active.value}?before=${turns.value[0].number}`);
    if (!working.value || selected !== visit.value) return;
    const height = feed.value?.scrollHeight || 0;
    turns.value = [...data.turns, ...turns.value];
    older.value = data.hasOlder;
    await nextTick();
    if (feed.value && selected === visit.value) feed.value.scrollTop += feed.value.scrollHeight - height;
  } catch (error) {
    if (working.value && selected === visit.value && !handleAuth(error)) earlierError.value = error.message;
  } finally {
    if (selected === visit.value) earlierBusy.value = false;
  }
}

async function newConversation() {
  rememberConversationView(null, null);
  if (route.query.chat || route.query.example || route.query.turn) {
    await router.push(conversationRoute(null));
  } else {
    await openRoom(false, true);
  }
  await nextTick();
  input.value?.focus();
}

function chooseExample(query) {
  draft.value = query;
  input.value?.focus();
}

function sameInput(a, b) {
  return a.query === b.query && a.categoryId === b.categoryId && a.availableOnly === b.availableOnly
    && a.expectedTurn === b.expectedTurn && a.refinement === b.refinement && a.mode === b.mode;
}

async function send(option = null) {
  const query = option ?? draft.value.trim();
  if (!query || pending.value || roomBusy.value || roomError.value || optionsBusy.value) return;
  const selected = visit.value;
  const base = { query, ...filters, expectedTurn: summary.value?.latestTurn ?? 0, refinement: option != null, mode: mode.value };
  const previous = retry && sameInput(retry.body, base) ? retry : null;
  const id = active.value ?? previous?.id ?? crypto.randomUUID();
  const body = { ...base, requestId: previous?.body.requestId ?? crypto.randomUUID() };
  const submission = { id, body, visit: selected };
  pending.value = submission;
  retry = submission;
  sendError.value = null;
  void scrollToLatest();
  try {
    const response = await api(`${endpoint}/${id}/turns`, { method: "POST", body });
    if (!working.value) return;
    void loadHistory();
    if (selected !== visit.value) return;
    retry = null;
    if (option == null) draft.value = "";
    if (!active.value) {
      rememberConversationView(id, { draft: draft.value, filters: { ...filters }, mode: body.mode });
      await router.replace(conversationRoute(id));
    } else if (response.conversation.latestTurn !== response.turn.number) {
      await openRoom(true);
    } else {
      summary.value = response.conversation;
      turns.value = [...turns.value.filter(turn => turn.number !== response.turn.number), response.turn];
      directions.value = response.directions ?? [];
      anchor = null;
      void scrollToLatest();
    }
  } catch (error) {
    if (!working.value || selected !== visit.value || handleAuth(error)) return;
    if (error.code === "CONVERSATION_CHANGED" && active.value) {
      retry = null;
      await openRoom(true);
      if (working.value && active.value === id && !roomError.value) sendError.value = error;
    } else {
      sendError.value = error;
    }
  } finally {
    if (pending.value === submission) pending.value = null;
  }
}

function retrySubmission() {
  if (retry) void send(retry.body.refinement ? retry.body.query : null);
}

function onEnter(event) {
  if (event.shiftKey || event.ctrlKey || event.metaKey || event.altKey) return;
  event.preventDefault();
  if (!event.isComposing && event.keyCode !== 229 && !event.repeat && canSend.value) void send();
}

function confirmDelete(item) {
  deleteDialog.value = {
    title: "删除这段对话？",
    text: `「${item.title}」及其中的消息将从你的历史中删除。`,
    fields: [],
    submit: "删除对话",
    async save() {
      try {
        await api(`${endpoint}/${item.id}`, { method: "DELETE" });
        return item.id;
      } catch (error) {
        handleAuth(error);
        throw error;
      }
    },
  };
}

async function deleted(_, id) {
  if (active.value === id) {
    await router.replace(conversationRoute(null));
    await nextTick();
    input.value?.focus();
  }
  rememberConversationView(id, null);
  void loadHistory();
}

watch(() => route.fullPath, () => { if (route.name === "recommendations") void openRoom(); }, { immediate: true });
onBeforeUnmount(() => { remember(); mounted = false; });
void loadHistory();
void loadCategories();
void loadOptions();
</script>

<template>
  <div class="reading-workspace">
    <aside class="reading-sidebar" aria-label="对话历史">
      <div class="side-top">
        <span class="side-kicker">READING ROOM</span>
        <button class="btn primary new-conversation" type="button" @click="newConversation">
          <Icon name="plus" />新建对话
        </button>
      </div>
      <nav class="history-panel" aria-label="历史对话">
        <h2>历史对话</h2>
        <p v-if="historyBusy && !history.length" class="meta" role="status">正在读取历史…</p>
        <p v-else-if="!history.length && !historyError" class="meta">发出第一条荐书需求后，对话会保存在这里。</p>
        <ul v-if="history.length" class="history-list">
          <li v-for="item in history" :key="item.id" :class="{ selected: item.id === active }">
            <RouterLink :to="conversationRoute(item.id)" :aria-current="item.id === active ? 'page' : undefined"
              :title="item.title" class="history-link">
              <span>{{ item.title }}</span><time :datetime="item.updatedAt">{{ stamp(item.updatedAt) }}</time>
            </RouterLink>
            <button class="history-delete" type="button" :aria-label="`删除对话：${item.title}`" title="删除对话"
              :disabled="pending?.id === item.id" @click="confirmDelete(item)"><Icon name="trash-2" /></button>
          </li>
        </ul>
        <p v-if="historyError" class="feedback" role="alert">{{ historyError }} <button class="text-button" type="button" @click="loadHistory()">重试</button></p>
        <button v-else-if="historyMore" class="text-button" type="button" :disabled="historyBusy" @click="loadHistory(true)">更多对话</button>
      </nav>
      <RouterLink class="shelf-link" to="/catalog"><Icon name="book-open" />馆藏检索<Icon name="arrow-up-right" /></RouterLink>
    </aside>

    <section class="reading-room" aria-labelledby="reading-heading">
      <header class="room-header">
        <div>
          <span class="room-kicker">馆藏探索 / READING DISCOVERY</span>
          <h1 id="reading-heading">智能荐书</h1>
        </div>
        <span class="room-label" :title="roomLabel">{{ roomLabel }}</span>
      </header>

      <div ref="feed" class="chat-feed" tabindex="0" aria-label="对话内容" :aria-busy="roomBusy">
        <div class="chat-thread">
          <p v-if="roomBusy" class="meta room-note" role="status">正在读取对话…</p>
          <div v-else-if="roomError" class="room-note" role="alert">
            <p>{{ roomError }}</p>
            <button class="btn quiet" type="button" @click="openRoom(true)">重新加载</button>
            <button class="btn quiet" type="button" @click="newConversation">新建对话</button>
          </div>
          <template v-else>
            <div v-if="!turns.length && !currentPending" class="chat-welcome">
              <span class="reading-mark" aria-hidden="true"><Icon name="book-open" /></span>
              <p class="room-kicker">从一句话开始</p>
              <h2>今天想读点什么？</h2>
              <p>说说感兴趣的主题、已有基础，或你想解决的问题。我会从馆藏里找，并和你一起缩小方向。</p>
              <div class="chat-examples" role="group" aria-label="阅读需求示例">
                <button v-for="example in recommendationExamples" :key="example.id" class="btn quiet" type="button"
                  @click="chooseExample(example.query)">{{ example.label }}<Icon name="arrow-up-right" /></button>
              </div>
            </div>
            <div v-if="older" class="earlier-toolbar">
              <button class="btn quiet" type="button" :disabled="earlierBusy" @click="loadEarlier">{{ earlierBusy ? "正在读取…" : "查看更早消息" }}</button>
              <p v-if="earlierError" class="feedback" role="alert">{{ earlierError }}</p>
            </div>
            <article v-for="turn in turns" :key="turn.number" class="chat-turn" :data-turn="turn.number">
              <div class="user-message"><span class="meta">你</span><p>{{ turn.question }}</p></div>
              <div class="assistant-message">
                <span class="assistant-mark" aria-hidden="true"><Icon name="sparkles" /></span>
                <div class="assistant-body">
                  <p class="speaker">荐书助手 <span v-if="turn.mode" class="turn-mode">{{ modeLabels[turn.mode] }}</span></p>
                  <p>{{ turn.answer }}</p>
                  <div v-if="turn.books.length" class="chat-books" @click.capture="beforeBookClick($event, turn.number)">
                    <BookTiles :items="turn.books" :link-to="book => detailLink(book, turn.number)" heading="h3">
                      <template #notes="{ book }">
                        <p v-if="book.direction" class="book-direction">{{ book.direction }}</p>
                        <p v-if="book.reason" class="meta book-reason">{{ book.reason }}</p>
                        <blockquote v-if="book.evidenceExcerpt" class="book-evidence">
                          <strong>{{ book.evidenceField === "TOC_SUMMARY" ? "目录摘要" : "馆藏简介" }}</strong>
                          <span>{{ book.evidenceExcerpt }}</span>
                        </blockquote>
                      </template>
                    </BookTiles>
                  </div>
                  <template v-if="turn.number === summary?.latestTurn && directions.length">
                    <p v-if="turn.refinement" class="chat-direction-prompt">还想看看其他方向的书吗？</p>
                    <div class="chat-directions" role="group" aria-label="继续探索">
                      <button v-for="direction in directions" :key="direction" class="btn quiet" type="button"
                        :disabled="!!pending || optionsBusy" @click="send(direction)">{{ direction }}<Icon name="arrow-right" /></button>
                    </div>
                  </template>
                </div>
              </div>
            </article>
            <div v-if="currentPending" class="chat-turn" aria-busy="true">
              <div class="user-message"><span class="meta">你</span><p>{{ currentPending.body.query }}</p></div>
              <div class="assistant-message waiting">
                <span class="assistant-mark" aria-hidden="true"><Icon name="sparkles" /></span>
                <p role="status">正在馆藏里找合适的书…</p>
              </div>
            </div>
          </template>
        </div>
      </div>

      <form class="chat-composer" @submit.prevent="send()">
        <div v-if="sendError" class="chat-error" role="alert">
          <p>{{ sendError.message }}</p>
          <RouterLink v-if="errorLink" :to="errorLink.path">{{ errorLink.text }}<Icon name="arrow-up-right" /></RouterLink>
          <button v-if="!sendError.status || sendError.status >= 500 || sendError.status === 429 || sendError.code === 'CONVERSATION_BUSY'"
            class="text-button" type="button" @click="retrySubmission">重试</button>
        </div>
        <div class="composer-box">
          <label class="sr-only" for="reading-prompt">阅读需求</label>
          <textarea id="reading-prompt" ref="input" v-model="draft" :maxlength="queryLimit" rows="2"
            :readonly="!!currentPending" :disabled="roomBusy || !!roomError" placeholder="想找什么书？也可以告诉我你想再深入哪一步…"
            @keydown.enter="onEnter"></textarea>
          <div class="composer-tools">
            <div class="composer-filters">
              <label class="sr-only" for="reading-category">馆藏分类</label>
              <select id="reading-category" v-model="filters.categoryId" :disabled="!!currentPending || !!roomError || roomBusy || categoryError">
                <option :value="null">全部分类</option>
                <option v-for="category in categories" :key="category.id" :value="category.id">{{ category.name }}</option>
              </select>
              <label class="availability-toggle"><input v-model="filters.availableOnly" type="checkbox" :disabled="!!currentPending || !!roomError || roomBusy">只看当前可借</label>
              <button v-if="categoryError" class="text-button" type="button" @click="loadCategories">重试加载分类</button>
            </div>
            <button class="btn primary" type="submit" :disabled="!canSend"><Icon name="arrow-up-right" />发送</button>
          </div>
          <div class="composer-modes" role="group" aria-label="荐书模式">
            <label class="mode-switch">
              <input type="checkbox" role="switch" :checked="mode === 'CHAT_ASSISTED'" :disabled="modeDisabled"
                aria-describedby="recommendation-mode-hint" @change="toggleMode('CHAT_ASSISTED', $event.target.checked)">
              Chat 补搜
            </label>
            <label class="mode-switch">
              <input type="checkbox" role="switch" :checked="mode === 'CHAT_ONLY'" :disabled="modeDisabled"
                aria-describedby="recommendation-mode-hint" @change="toggleMode('CHAT_ONLY', $event.target.checked)">
              仅用 Chat
            </label>
            <span id="recommendation-mode-hint" class="mode-hint">{{ modeHint }}</span>
            <button v-if="optionsError" class="text-button" type="button" @click="loadOptions">重试</button>
          </div>
        </div>
        <p class="composer-note"><span>Enter 发送 · Shift+Enter 换行</span><span>借阅状态以当前馆藏为准</span></p>
      </form>
    </section>
    <DeskDialog v-if="deleteDialog" :model="deleteDialog" @saved="deleted" @closed="deleteDialog = null" />
  </div>
</template>

<style scoped>
.reading-workspace { display:grid; grid-template-columns:clamp(210px,19vw,274px) minmax(0,1fr); grid-template-rows:minmax(0,1fr); height:calc(100dvh - 75px); min-height:585px; background:var(--white); }
.reading-sidebar { display:grid; grid-template-rows:auto minmax(0,1fr) auto; background:var(--soft); border-right:1px solid var(--line); min-width:0; }
.side-top { padding:23px 20px 15px; }
.side-kicker,.room-kicker { color:var(--blue); font-size:11px; letter-spacing:.16em; font-weight:750; }
.new-conversation { width:100%; margin-top:10px; justify-content:flex-start; }
.history-panel { overflow:auto; padding:7px 12px 14px; scrollbar-width:thin; }
.history-panel h2,.history-panel > p { padding-inline:9px; }
.history-panel h2 { font-size:13px; color:var(--muted); margin-bottom:9px; }
.history-list { list-style:none; padding:0; display:grid; gap:4px; }
.history-list li { display:grid; grid-template-columns:minmax(0,1fr) 44px; align-items:center; border:1px solid transparent; border-radius:7px; }
.history-list li:hover,.history-list li:focus-within { background:#eaf0ff; }
.history-list li.selected { border-color:#bfccfa; background:#e7eeff; }
.history-link { min-width:0; display:grid; align-content:center; min-height:54px; padding:4px 9px; line-height:1.4; }
.history-link span { font-size:14px; font-weight:650; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.history-link time { font-size:11px; color:var(--muted); margin-top:3px; }
.history-delete { display:grid; place-items:center; width:44px; height:44px; background:transparent; border:0; border-radius:6px; color:var(--muted); }
.history-delete svg { width:15px; height:15px; }
.history-delete:hover { color:var(--danger); }
.text-button { color:var(--blue); background:transparent; border:0; padding:4px 6px; text-decoration:underline; text-underline-offset:3px; min-height:36px; }
.shelf-link { display:flex; align-items:center; gap:9px; min-height:52px; padding:5px 20px; border-top:1px solid var(--line); color:var(--muted); font-size:13px; }
.shelf-link:hover { color:var(--blue); }
.shelf-link svg:last-child { margin-left:auto; width:15px; height:15px; }
.reading-room { min-width:0; display:grid; grid-template-rows:auto minmax(0,1fr) auto; }
.room-header { display:flex; align-items:center; justify-content:space-between; gap:24px; border-bottom:1px solid var(--line); padding:12px clamp(20px,4vw,50px); }
.room-header h1 { font:750 25px/1.3 var(--library-serif); }
.room-label { max-width:44%; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; font-size:13px; color:var(--muted); }
.chat-feed { overflow:auto; padding:22px clamp(14px,3vw,40px); scrollbar-width:thin; }
.chat-feed:focus-visible { outline-offset:-3px; }
.chat-thread,.chat-composer { width:min(100%,790px); margin-inline:auto; }
.chat-thread { min-height:100%; display:flex; flex-direction:column; }
.chat-welcome { align-self:center; width:min(100%,570px); margin:auto; padding:20px 0 30px; text-align:center; }
.reading-mark { width:62px; height:62px; border-radius:12px; margin:0 auto 16px; display:grid; place-items:center; background:#e8eeff; color:var(--blue); }
.reading-mark svg { width:29px; height:29px; }
.chat-welcome h2 { font:800 clamp(28px,3.1vw,44px)/1.3 var(--library-serif); margin:4px 0 12px; }
.chat-welcome > p:not(.room-kicker) { color:var(--muted); }
.chat-examples,.chat-directions { display:flex; flex-wrap:wrap; gap:7px; }
.chat-examples { justify-content:center; margin-top:19px; }
.chat-examples .btn:hover,.chat-directions .btn:hover { border-color:var(--blue); background:#eef2ff; }
.room-note,.earlier-toolbar { text-align:center; padding:14px 0; }
.room-note .btn { margin:10px 4px 0; }
.chat-turn { display:grid; gap:15px; margin-bottom:28px; }
.user-message { justify-self:end; max-width:85%; min-width:55px; }
.user-message .meta { display:block; text-align:right; margin-right:3px; }
.user-message p { background:#eaf0ff; border:1px solid #d1ddff; border-radius:14px 4px 14px 14px; padding:10px 14px; white-space:pre-wrap; overflow-wrap:anywhere; }
.assistant-message { display:grid; grid-template-columns:32px minmax(0,1fr); align-items:start; gap:10px; }
.assistant-mark { display:grid; place-items:center; width:32px; height:32px; background:#e8eeff; color:var(--blue); border-radius:7px; }
.assistant-mark svg { width:17px; height:17px; }
.assistant-body > p { white-space:pre-wrap; overflow-wrap:anywhere; }
.speaker { font-size:13px; font-weight:750; margin:0 0 4px; }
.turn-mode { margin-left:5px; padding:2px 6px; border-radius:4px; color:var(--muted); background:var(--soft); font-size:11px; font-weight:500; }
.waiting { align-items:center; color:var(--muted); }
.chat-books { margin:10px 0 0; }
.chat-books :deep(.books.with-notes) { grid-template-columns:minmax(0,1fr); gap:7px; }
.chat-books :deep(.book) { min-width:0; align-items:start; grid-template-columns:44px minmax(0,1fr); padding:10px 12px; gap:10px; }
.chat-books :deep(.book h3) { font:720 17px/1.38 var(--library-serif); overflow-wrap:anywhere; }
.chat-books :deep(.book .cover svg) { width:15px; height:15px; }
.book-direction { color:var(--blue); font-size:13px; margin-top:4px; }
.book-reason { margin-top:3px; }
.book-evidence { color:var(--muted); margin:5px 0 0; font-size:13px; border-left:2px solid #bfcdfa; padding-left:8px; overflow-wrap:anywhere; }
.book-evidence strong { color:var(--ink); margin-right:7px; }
.chat-direction-prompt,.chat-directions { margin-top:10px; }
.chat-composer { padding:0 16px 10px; background:var(--white); }
.composer-box { border:1px solid #b9c6e7; border-radius:11px; box-shadow:0 4px 15px #233c9010; }
.composer-box:focus-within { border-color:var(--blue); }
.composer-box textarea { border:0; background:transparent; padding:11px 13px; width:100%; min-height:56px; max-height:105px; display:block; resize:vertical; outline-offset:-3px; }
.composer-tools,.composer-filters,.composer-note { display:flex; gap:10px; flex-wrap:wrap; align-items:center; }
.composer-tools { justify-content:space-between; padding:0 8px 7px 10px; }
.composer-filters select { min-width:105px; width:auto; min-height:36px; font-size:13px; padding-block:4px; }
.availability-toggle { display:flex; gap:5px; align-items:center; font-size:13px; min-height:36px; }
.availability-toggle input { accent-color:var(--blue); }
.composer-tools .btn { min-height:40px; }
.composer-modes { display:flex; flex-wrap:wrap; align-items:center; gap:0 14px; padding:0 10px; border-top:1px solid var(--line); }
.mode-switch { display:inline-flex; align-items:center; gap:6px; min-height:44px; font-size:13px; cursor:pointer; }
.mode-switch input { appearance:none; position:relative; width:29px; height:16px; margin:0; border:1px solid #7c889e; border-radius:40px; background:var(--soft); cursor:inherit; }
.mode-switch input::before { content:""; position:absolute; width:10px; height:10px; top:2px; left:2px; border-radius:50%; background:#586481; }
.mode-switch input:checked { border-color:var(--blue); background:var(--blue); }
.mode-switch input:checked::before { left:15px; background:white; }
.mode-switch:has(input:disabled) { opacity:.65; cursor:default; }
.mode-hint { color:var(--muted); font-size:12px; }
@media (forced-colors:active) { .mode-switch input { appearance:auto; } .mode-switch input::before { display:none; } }
.composer-note { justify-content:space-between; padding:5px 2px 0; font-size:11px; color:var(--muted); }
.chat-error { display:flex; flex-wrap:wrap; gap:3px 8px; align-items:center; padding:4px 5px; color:var(--danger); font-size:13px; }
.chat-error a { display:inline-flex; align-items:center; gap:2px; color:var(--blue); text-decoration:underline; }
.chat-error svg { width:13px; height:13px; }
.sr-only { position:absolute; width:1px; height:1px; overflow:hidden; clip-path:inset(50%); white-space:nowrap; }
</style>
