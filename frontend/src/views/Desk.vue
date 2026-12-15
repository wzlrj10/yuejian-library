<script setup>
import { onUnmounted, ref, shallowRef } from "vue";
import { useRoute, useRouter } from "vue-router";
import { setAccount } from "../api";
import { adminTabs, librarianTabs, loadDesk, loanStates } from "../desk";
import DeskDialog from "../components/DeskDialog.vue";
import DeskTable from "../components/DeskTable.vue";
import Icon from "../components/Icon.vue";
import Pager from "../components/Pager.vue";

const route = useRoute();
const router = useRouter();
const { path, fullPath, query } = route;
const admin = path === "/admin";
const tabs = admin ? adminTabs : librarianTabs;
const tab = tabs.some(([key]) => key === query.tab) ? query.tab : tabs[0][0];
const content = shallowRef(null);
const lookup = shallowRef(null);
const opened = shallowRef(null);
const error = ref("");
const success = ref("");
const loading = ref(true);
let current = true;
let openRequest = 0;
onUnmounted(() => { current = false; });

async function open(action) {
  if (typeof action.model !== "function") {
    openRequest++;
    opened.value = action.model;
    return;
  }
  const request = ++openRequest;
  error.value = "";
  try {
    const model = await action.model();
    if (current && request === openRequest) opened.value = model;
  } catch (failure) {
    if (!current || request !== openRequest) return;
    if (failure.status === 401) {
      setAccount(null);
      void router.replace({ path: "/login", query: { next: fullPath } });
      return;
    }
    error.value = failure.message;
  }
}
function search(event) {
  void router.push({ path, query: { ...Object.fromEntries(new FormData(event.currentTarget)), tab } });
}
async function load() {
  loading.value = true;
  error.value = "";
  try {
    content.value = await loadDesk(tab, query, admin);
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
function saved(model, result) {
  if (!current) return;
  if (model.lookup) lookup.value = result;
  else {
    success.value = typeof model.message === "function" ? model.message(result) : model.message || "操作已完成。";
    void load();
  }
}
void load();
</script>

<template>
  <div class="page-head"><p class="folio">{{ admin ? "Administration" : "Library Desk" }}</p><h1>{{ admin ? "系统后台" : "馆员工作台" }}</h1></div>
  <nav class="tabs" aria-label="工作台">
    <RouterLink v-for="[key, label] in tabs" :key="key" v-slot="{ href, navigate }" :to="{ path, query: { tab: key } }" custom>
      <a class="bench-tab" :href="href" :aria-current="tab === key ? 'page' : undefined" @click="navigate">{{ label }}</a>
    </RouterLink>
  </nav>
  <p class="feedback" role="alert">{{ error }}</p><p class="desk-success" role="status">{{ success }}</p>
  <p v-if="loading" class="status-text" role="status">正在读取…</p>
  <template v-if="content">
    <div v-if="content.title" class="desk-toolbar"><h2>{{ content.title }}</h2>
      <RouterLink v-if="content.needsCategory" class="btn primary" :to="{ path, query: { tab: 'categories' } }">先添加分类</RouterLink>
      <button v-for="action in content.actions" :key="action.label" class="btn primary" type="button" @click="open(action)">
        <Icon v-if="action.icon" :name="action.icon" />{{ action.label }}
      </button>
    </div>
    <form v-else-if="content.day" class="tool-line" @submit.prevent="search">
      <label>书单日期<input type="date" name="date" required :value="content.day"></label><button class="btn quiet" type="submit">查看</button>
      <button v-for="action in content.actions" :key="action.label" class="btn quiet" type="button" @click="open(action)">{{ action.label }}</button>
    </form>
    <div v-else-if="content.actions?.length" class="tool-line">
      <button v-for="action in content.actions" :key="action.label" class="btn quiet" type="button" @click="open(action)">{{ action.label }}</button>
    </div>
    <div v-if="lookup" aria-live="polite"><DeskTable :table="lookup" /></div>
    <form v-if="content.search" class="tool-line" @submit.prevent="search">
      <input :aria-label="content.search" type="search" name="q" :value="query.q || ''" :placeholder="content.search" maxlength="200">
      <select v-if="content.filterState" name="state" aria-label="借阅状态" :value="query.state || ''">
        <option value="">全部状态</option><option v-for="[state, label] in loanStates" :key="state" :value="state">{{ label }}</option>
      </select>
      <button class="btn quiet" type="submit"><Icon name="search" />查询</button>
    </form>
    <DeskTable :table="content.table" @action="open" /><Pager v-if="content.page" :data="content.page" />
  </template>
  <DeskDialog v-if="opened" :model="opened" @closed="opened = null" @saved="saved" />
</template>
