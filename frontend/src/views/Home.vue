<script setup>
import { onMounted, onUnmounted, ref, watch } from "vue";
import { api, navigation, session, stamp } from "../api";
import { brandDescription, brandName } from "../brand";
import Icon from "../components/Icon.vue";
import { pythonDataExample } from "../recommendationExamples";

const notices = ref([]);
const featuredBooks = ref({});
const heroArtwork = ref(null);
const serviceCards = ref(null);
const shelfCards = ref(null);
const plates = [
  ["catalog", "/catalog", "馆藏检索", "书名 · 作者 · ISBN"],
  ["picks", "/daily-picks", "今日推荐", "人工书单 · 借阅热门"],
  ["discover", "/recommendations", "智能荐书", "按阅读兴趣找书"],
];
const selections = [
  { topic: "Java · 程序设计", title: "Java核心技术 卷 I：基础知识", author: "Cay S. Horstmann", mark: "Jv", keyword: "Java" },
  { topic: "Python · 数据分析", title: "利用Python进行数据分析", author: "Wes McKinney", mark: "Py", keyword: "Python" },
  { topic: "C · 编程基础", title: "C程序设计语言", author: "Brian W. Kernighan、Dennis M. Ritchie", mark: "C", keyword: "C程序" },
  { topic: "网络 · 计算机基础", title: "计算机网络：自顶向下方法", author: "James F. Kurose、Keith W. Ross", mark: "Net", keyword: "计算机网络" },
];

function selectionLink(selection) {
  const book = featuredBooks.value[selection.title];
  if (book) return `/catalog/${book.id}`;
  return { name: "catalog", query: {
    q: book === null ? selection.keyword : selection.title,
    field: "TITLE",
    ...(book === null ? {} : { mode: "EXACT", open: "book" }),
  } };
}

watch(() => session.account, async (account, _, onCleanup) => {
  featuredBooks.value = {};
  if (!account) return;
  let current = true;
  onCleanup(() => { current = false; });
  const results = await Promise.allSettled(selections.map(async ({ title }) => {
    const params = new URLSearchParams({ q: title, field: "TITLE", mode: "EXACT", size: "1" });
    const { items } = await api(`/api/books?${params}`);
    return [title, items[0] ?? null];
  }));
  if (current) featuredBooks.value = Object.fromEntries(results
    .filter(result => result.status === "fulfilled").map(result => result.value));
}, { immediate: true });

watch(() => session.account, async (account, previous, onCleanup) => {
  notices.value = [];
  if (!account) return;
  let current = true;
  onCleanup(() => { current = false; });
  try {
    const result = await api("/api/announcements?size=3");
    if (current) notices.value = result.items;
  } catch { /* Keep the bulletin link available. */ }
}, { immediate: true });

let stopMotion;
onMounted(() => {
  const artwork = heroArtwork.value;
  const groups = [serviceCards.value, shelfCards.value];
  const desktopMotion = window.matchMedia("(min-width: 1024px) and (prefers-reduced-motion: no-preference)");
  const maxShift = 56;
  let frame;
  let shift;
  let observer;
  let started = false;

  function paint() {
    frame = undefined;
    const nextShift = Math.min(maxShift, Math.max(0, window.scrollY * 0.13));
    if (nextShift === shift) return;
    shift = nextShift;
    artwork.style.setProperty("--hero-shift", `${shift}px`);
  }

  function onScroll() {
    if (frame === undefined && (shift !== maxShift || window.scrollY * 0.13 < maxShift)) {
      frame = window.requestAnimationFrame(paint);
    }
  }

  function stopEffects() {
    window.removeEventListener("scroll", onScroll);
    if (frame !== undefined) window.cancelAnimationFrame(frame);
    frame = shift = undefined;
    artwork.classList.remove("hero-parallax");
    artwork.style.removeProperty("--hero-shift");
    observer?.disconnect();
    groups.forEach(group => group.removeAttribute("data-reveal"));
  }

  function syncMotion() {
    if (!desktopMotion.matches) {
      stopEffects();
      return;
    }
    artwork.classList.add("hero-parallax");
    paint();
    window.addEventListener("scroll", onScroll, { passive: true });
    if (started || !("IntersectionObserver" in window)) return;
    started = true;
    observer = new IntersectionObserver(entries => {
      for (const { target, isIntersecting } of entries) {
        if (!isIntersecting) continue;
        target.dataset.reveal = "shown";
        observer.unobserve(target);
      }
    });
    for (const group of groups) {
      if (group.getBoundingClientRect().top >= window.innerHeight) {
        group.dataset.reveal = "pending";
        observer.observe(group);
      }
    }
  }

  syncMotion();
  desktopMotion.addEventListener("change", syncMotion);
  stopMotion = () => {
    desktopMotion.removeEventListener("change", syncMotion);
    stopEffects();
  };
});
onUnmounted(() => stopMotion?.());
</script>

<template>
  <section class="hero">
    <img ref="heroArtwork" class="hero-artwork" src="/assets/library-hero.webp" alt="" fetchpriority="high" width="1700" height="900">
    <div class="wrap hero-grid">
      <div class="hero-copy">
        <h1 class="hero-wordmark">{{ brandName }}</h1>
        <p class="hero-description">{{ brandDescription }}</p>
        <p>在书页之间，读到更大的世界。</p>
        <div class="actions">
          <RouterLink class="btn white" to="/catalog">馆藏检索<Icon name="search" /></RouterLink>
          <RouterLink class="btn outline" to="/daily-picks">今日推荐<Icon name="arrow-up-right" /></RouterLink>
        </div>
        <a class="scroll-cue" href="#reading"><Icon name="arrow-down" />向下浏览</a>
      </div>
      <aside class="access-ticket" aria-label="读者服务">
        <div class="ticket-head"><strong>读者服务</strong><span class="folio">Library Index</span></div>
        <RouterLink v-for="[href, label] in navigation" :key="href" class="ticket-link" :to="href">{{ label }}<Icon name="arrow-up-right" /></RouterLink>
      </aside>
    </div>
  </section>
  <section id="reading" class="chapter"><div class="wrap">
    <div class="chapter-head"><div><p class="folio">01 / The Reading Room</p><h2>从一本书开始</h2></div></div>
    <div ref="serviceCards" class="triptych">
      <RouterLink v-for="[plate, href, label, desc] in plates" :key="href" class="plate-link" :to="href">
        <img :src="`/assets/plate-${plate}.webp`" alt="" loading="lazy" width="680" height="480">
        <span class="plate-label"><strong>{{ label }}</strong><Icon name="arrow-up-right" /><small>{{ desc }}</small></span>
      </RouterLink>
    </div>
    <div class="discovery-note">
      <div class="discovery-label"><Icon name="sparkles" /><strong>智能荐书</strong></div>
      <RouterLink class="discovery-example" :to="{ path: '/recommendations', query: { example: pythonDataExample.id } }">
        <span>试问：「{{ pythonDataExample.query }}」</span><Icon name="arrow-up-right" />
      </RouterLink>
    </div>
  </div></section>
  <section class="chapter featured-chapter" aria-labelledby="featured-heading"><div class="wrap">
    <div class="chapter-head featured-heading">
      <div><p class="folio">02 / From the Shelves</p><h2 id="featured-heading">馆藏精选</h2></div>
      <RouterLink class="btn quiet" to="/catalog">浏览全部馆藏<Icon name="arrow-up-right" /></RouterLink>
    </div>
    <p class="featured-intro">计算机与技术书架：从写下第一行代码，到弄懂一次网页访问。</p>
    <ul ref="shelfCards" class="featured-grid">
      <li v-for="(selection, index) in selections" :key="selection.title">
        <RouterLink class="featured-book" :to="selectionLink(selection)">
          <span class="featured-cover" aria-hidden="true">
            <span class="featured-cover-index">CS / 0{{ index + 1 }}</span>
            <span class="featured-mark">{{ selection.mark }}</span>
          </span>
          <span class="featured-record">
            <span class="featured-topic">{{ selection.topic }}</span>
            <strong class="featured-title">{{ selection.title }}</strong>
            <span class="featured-author">{{ selection.author }}</span>
            <span class="featured-link">
              <span v-if="featuredBooks[selection.title]" class="availability"
                :class="{ empty: !featuredBooks[selection.title].stockAvailable }">
                {{ featuredBooks[selection.title].stockAvailable ? `可借 ${featuredBooks[selection.title].stockAvailable} 册` : "暂无可借" }}
              </span>
              <span v-else>{{ featuredBooks[selection.title] === null ? "浏览同主题图书" : "查找此书" }}</span>
              <Icon name="arrow-up-right" />
            </span>
          </span>
        </RouterLink>
      </li>
    </ul>
  </div></section>
  <section class="chapter notices-band"><div class="wrap split-heading">
    <div><p class="folio">03 / Bulletin</p><h2>馆内公告</h2></div>
    <ul id="home-notices" class="index-list">
      <li v-for="notice in notices" :key="notice.id"><RouterLink :to="`/announcements/${notice.id}`">
        <time>{{ stamp(notice.publishedAt) }}</time><strong>{{ notice.title }}</strong><Icon name="arrow-up-right" />
      </RouterLink></li>
      <li v-if="!notices.length"><RouterLink to="/announcements"><span class="num">01</span><strong>查看图书馆公告</strong><Icon name="arrow-up-right" /></RouterLink></li>
    </ul>
  </div></section>
  <section class="closing">
    <img src="/assets/library-plate.webp" alt="" loading="lazy" width="1500" height="1053">
    <h2>下一本，读什么？</h2><div class="actions"><RouterLink class="btn white" to="/catalog">浏览馆藏<Icon name="arrow-up-right" /></RouterLink></div>
  </section>
</template>

<style scoped src="./home.css"></style>
