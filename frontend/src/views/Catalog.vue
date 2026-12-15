<script setup>
import { computed, reactive, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, coverPath, queryString, setAccount } from "../api";
import Icon from "../components/Icon.vue";
import Pager from "../components/Pager.vue";

const fields = [
  ["ALL", "全部字段"], ["TITLE", "书名"], ["AUTHOR", "作者"], ["ISBN", "ISBN"],
];
const modes = [["FUZZY", "模糊"], ["EXACT", "精确"]];
const route = useRoute();
const router = useRouter();
const filters = reactive({ q: "", field: "ALL", mode: "FUZZY" });
const categories = ref([]);
const data = ref(null);
const loading = ref(true);
const error = ref("");
const searchError = ref("");
const refresh = ref(0);
const failedCovers = reactive(new Set());
const categoryId = computed(() => String(route.query.categoryId || "0"));
const categoryNames = computed(() => new Map(categories.value.map(entry => [entry.id, entry.name])));
const categoryOptions = computed(() => [{ id: 0, name: "全部分类" }, ...categories.value]);
const canReset = computed(() => Boolean(route.query.q || route.query.page || (route.query.field && route.query.field !== "ALL")
  || route.query.mode === "EXACT" || categoryId.value !== "0"));

function search() {
  const q = filters.q.trim();
  if (filters.field === "ISBN" && q && !/^(?:\d{9}[\dXx]|97[89]\d{10})$/.test(q.replace(/[\s-]/g, ""))) {
    searchError.value = "请输入有效的 ISBN-10 或 ISBN-13。";
    return;
  }
  searchError.value = "";
  const query = {};
  if (q) query.q = q;
  if (filters.field !== "ALL") query.field = filters.field;
  if (filters.mode !== "FUZZY") query.mode = filters.mode;
  if (categoryId.value !== "0") query.categoryId = categoryId.value;
  void router.push({ name: "catalog", query });
}

function categoryLink(id) {
  const query = { ...route.query };
  delete query.page;
  if (id) query.categoryId = String(id);
  else delete query.categoryId;
  return { name: "catalog", query };
}

function resetSearch() {
  filters.q = "";
  filters.field = "ALL";
  filters.mode = "FUZZY";
  searchError.value = "";
}

watch([() => route.query.q, () => route.query.field, () => route.query.mode], ([q, field, mode]) => {
  if (route.name !== "catalog") return;
  filters.q = typeof q === "string" ? q : "";
  filters.field = fields.some(([value]) => value === field) ? field : "ALL";
  filters.mode = mode === "EXACT" ? "EXACT" : "FUZZY";
  searchError.value = "";
}, { immediate: true });

watch([() => route.name === "catalog" ? route.fullPath : null, refresh], async ([path], _, onCleanup) => {
  if (!path) return;
  const { query } = route;
  error.value = "";
  loading.value = true;
  let current = true;
  onCleanup(() => { current = false; });
  try {
    const [bookPage, categoryList] = await Promise.all([
      api("/api/books?" + queryString(query)),
      categories.value.length ? categories.value : api("/api/categories"),
    ]);
    if (current) {
      if (query.open === "book" && query.q && query.field === "TITLE" && query.mode === "EXACT"
        && bookPage.totalItems === 1 && bookPage.items.length === 1) {
        await router.replace(`/catalog/${bookPage.items[0].id}`);
        return;
      }
      data.value = bookPage;
      categories.value = categoryList;
    }
  } catch (failure) {
    if (!current) return;
    if (failure.status === 401) {
      setAccount(null);
      void router.replace({ path: "/login", query: { next: path } });
    } else {
      error.value = failure.message;
    }
  } finally {
    if (current) loading.value = false;
  }
}, { immediate: true });

const books = computed(() => (data.value?.items || []).map(book => ({
  ...book,
  cover: coverPath(book),
  categoryName: categoryNames.value.get(book.categoryId),
})));
</script>

<template>
  <section class="catalog-banner" aria-labelledby="catalog-title">
    <img class="catalog-architecture" src="/assets/library-hero.webp" alt="" width="1700" height="900" fetchpriority="high">
    <div class="wrap catalog-banner-inner">
      <h1 id="catalog-title">馆藏检索</h1>
      <form id="catalog-search" class="catalog-search" role="search" aria-label="馆藏检索" @submit.prevent="search">
        <label class="sr-only" for="catalog-keyword">关键词</label>
        <div class="catalog-search-box">
          <Icon name="search" />
          <input id="catalog-keyword" v-model="filters.q" name="q" type="search" maxlength="200"
            placeholder="输入书名、作者或 ISBN" :aria-invalid="Boolean(searchError)"
            :aria-describedby="searchError ? 'catalog-search-error' : undefined" @input="searchError = ''">
          <button class="btn primary" type="submit">检索</button>
        </div>
        <div class="catalog-search-options">
          <label class="catalog-field" for="catalog-field">
            <span>检索字段</span>
            <select id="catalog-field" v-model="filters.field" name="field" @change="searchError = ''">
              <option v-for="[value, label] in fields" :key="value" :value="value">{{ label }}</option>
            </select>
          </label>
          <fieldset class="catalog-match">
            <legend class="sr-only">匹配方式</legend>
            <label v-for="[value, label] in modes" :key="value">
              <input v-model="filters.mode" type="radio" name="mode" :value="value">
              <span>{{ label }}</span>
            </label>
          </fieldset>
        </div>
        <p v-if="searchError" id="catalog-search-error" class="catalog-search-error" role="alert">{{ searchError }}</p>
      </form>
    </div>
  </section>

  <div class="catalog-shelves">
    <nav class="catalog-filter wrap" aria-labelledby="catalog-category">
      <strong id="catalog-category">图书分类</strong>
      <div class="catalog-categories">
        <RouterLink v-for="entry in categoryOptions" :key="entry.id" class="catalog-chip"
          :aria-current-value="String(entry.id) === categoryId ? 'true' : 'false'" :to="categoryLink(entry.id)">
          {{ entry.name }}
        </RouterLink>
      </div>
    </nav>
    <section id="catalog-results" class="wrap catalog-results" aria-labelledby="catalog-heading">
      <div class="catalog-results-head">
        <h2 id="catalog-heading">馆藏书目</h2>
        <p class="catalog-count" role="status">{{ loading ? "正在检索…" : error ? "" : "共 " + data.totalItems + " 本" }}</p>
        <RouterLink v-if="canReset" class="catalog-reset" :to="{ name: 'catalog' }" aria-current-value="false" @click="resetSearch">
          <Icon name="x" />清除筛选
        </RouterLink>
      </div>
      <div :aria-busy="loading">
        <div v-if="error" class="catalog-empty">
          <p role="alert">{{ error }}</p>
          <button class="btn quiet" type="button" @click="refresh++">重试</button>
        </div>
        <div v-else-if="books.length" class="catalog-grid">
          <RouterLink v-for="book in books" :key="book.id" class="catalog-card" :to="'/catalog/' + book.id">
            <span class="catalog-visual" :data-tone="book.categoryId % 4" aria-hidden="true">
              <img v-if="book.cover && !failedCovers.has(book.cover)" :src="book.cover" alt=""
                loading="lazy" decoding="async" @error="failedCovers.add(book.cover)">
              <span v-else class="catalog-bookplate"><Icon name="book-open" /></span>
            </span>
            <div class="catalog-record">
              <p v-if="book.categoryName" class="catalog-book-category">{{ book.categoryName }}</p>
              <h3>{{ book.title }}</h3>
              <p class="catalog-author">{{ book.author }}</p>
              <div class="catalog-holdings">
                <span class="availability" :class="{ empty: !book.stockAvailable }">
                  {{ book.stockAvailable ? "可借 " + book.stockAvailable + " 册" : "暂无可借" }}
                </span>
                <span v-if="book.shelfLocation" class="catalog-shelf">{{ book.shelfLocation }}</span>
                <Icon name="arrow-up-right" />
              </div>
            </div>
          </RouterLink>
        </div>
        <div v-else-if="!loading" class="catalog-empty">
          <Icon name="book-open" />
          <p>{{ data.totalItems ? "此页没有图书，请选择其他页码。" : "未找到符合条件的图书。试试其他关键词或分类。" }}</p>
        </div>
        <Pager v-if="data && !error" :data="data" />
      </div>
    </section>
  </div>
</template>

<style scoped src="./catalog.css"></style>
