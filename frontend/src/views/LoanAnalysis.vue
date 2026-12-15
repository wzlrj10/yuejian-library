<script setup>
import { computed, defineAsyncComponent, onUnmounted, ref } from "vue";
import { useRouter } from "vue-router";
import { api, setAccount } from "../api";
import Icon from "../components/Icon.vue";
import LibraryBanner from "../components/LibraryBanner.vue";

const AnalysisChart = defineAsyncComponent(() => import("../components/AnalysisChart.vue"));
const router = useRouter();
const days = ref(30);
const report = ref(null);
const loading = ref(false);
const error = ref("");
let revision = 0;
onUnmounted(() => { revision++; });

async function load(period) {
  days.value = period;
  const request = ++revision;
  report.value = null;
  error.value = "";
  loading.value = true;
  try {
    const result = await api(`/api/loan-analysis?days=${period}`);
    if (request === revision) report.value = result;
  } catch (failure) {
    if (request !== revision) return;
    if (failure.status === 401) {
      setAccount(null);
      void router.replace({ path: "/login", query: { next: "/loan-analysis" } });
    } else error.value = failure.message;
  } finally {
    if (request === revision) loading.value = false;
  }
}

const busyPeriod = computed(() => report.value?.borrowedTotal || report.value?.returnedTotal);
const periodLabel = computed(() => {
  const dates = report.value.trend;
  return `${dates[0].date} 至 ${dates.at(-1).date}`;
});
const numericAxis = { type: "value", min: 0, minInterval: 1, splitLine: { lineStyle: { color: "#e6eaf2" } } };
const tooltip = { trigger: "axis", renderMode: "richText", confine: true };
const chartText = { color: "#53596b", fontFamily: 'Inter, "Microsoft YaHei", sans-serif' };
const trendChart = computed(() => ({
  color: ["#1646db", "#217a5e"], textStyle: chartText, tooltip, animation: false,
  legend: { top: 0, textStyle: chartText },
  grid: { left: 40, right: 20, top: 38, bottom: 31 },
  xAxis: { type: "category", boundaryGap: false, data: report.value.trend.map(day => day.date.slice(5)) },
  yAxis: numericAxis,
  series: [
    { name: "借出", type: "line", symbolSize: 7, data: report.value.trend.map(day => day.borrowed) },
    { name: "归还", type: "line", symbol: "diamond", symbolSize: 7, lineStyle: { type: "dashed" },
      data: report.value.trend.map(day => day.returned) },
  ],
}));
const categoryChart = computed(() => ({
  color: ["#1646db"], textStyle: chartText, tooltip, animation: false,
  grid: { left: 124, right: 36, top: 4, bottom: 29 },
  xAxis: numericAxis,
  yAxis: { type: "category", inverse: true, data: report.value.categories.map(category => category.name),
    axisLabel: { width: 112, overflow: "truncate" }, axisTick: { show: false } },
  series: [{ name: "借出", type: "bar", barMaxWidth: 17, label: { show: true, position: "right" },
    data: report.value.categories.map(category => category.borrowCount) }],
}));

void load(days.value);
</script>

<template>
  <LibraryBanner title="借阅分析" folio="Library Circulation" plate="circulation" />
  <div class="analysis-band">
    <div class="wrap analysis-head">
      <div class="library-section-head"><h2>全馆借阅统计</h2><p v-if="report" class="meta">{{ periodLabel }}</p></div>
      <div class="analysis-period" role="group" aria-label="统计时间范围">
        <button v-for="period in [7, 30]" :key="period" type="button" :aria-pressed="days === period"
          @click="period !== days && load(period)">近 {{ period }} 天</button>
      </div>
    </div>
  </div>
  <section class="wrap analysis-content" aria-label="全馆借阅统计" :aria-busy="loading">
    <p v-if="loading" class="status-text" role="status">正在加载借阅统计…</p>
    <div v-else-if="error" class="tool-line"><p class="feedback" role="alert">{{ error }}</p>
      <button class="btn quiet" type="button" @click="load(days)">重试</button></div>
    <template v-else-if="report">
      <dl class="analysis-metrics">
        <div><dt>借出册次</dt><dd>{{ report.borrowedTotal }}</dd></div>
        <div><dt>归还册次</dt><dd>{{ report.returnedTotal }}</dd></div>
      </dl>
      <p v-if="!busyPeriod" class="placeholder" role="status">这段时间暂无借阅记录。</p>
      <template v-else>
        <section class="analysis-section">
          <h2>借还趋势</h2>
          <AnalysisChart :options="trendChart" :label="`借还趋势，借出 ${report.borrowedTotal} 册次，归还 ${report.returnedTotal} 册次`" />
        </section>
        <div class="analysis-split">
          <section class="analysis-section">
            <h2>热门在架图书</h2>
            <ol v-if="report.popularBooks.length" class="analysis-rank">
              <li v-for="(book, index) in report.popularBooks" :key="book.bookId">
                <RouterLink :to="`/catalog/${book.bookId}`">
                  <span class="num">{{ String(index + 1).padStart(2, "0") }}</span>
                  <span><strong>{{ book.title }}</strong><small>{{ book.author }}</small></span>
                  <span class="num">{{ book.borrowCount }} 次 <Icon name="arrow-up-right" /></span>
                </RouterLink>
              </li>
            </ol>
            <p v-else class="status-text">暂无在架图书上榜。</p>
          </section>
          <section class="analysis-section">
            <h2>分类借阅分布</h2>
            <AnalysisChart v-if="report.categories.length" class="categories" :options="categoryChart"
              :style="{ '--chart-height': `${Math.max(180, report.categories.length * 29 + 40)}px` }"
              :label="report.categories.map(category => `${category.name} ${category.borrowCount} 次`).join('，')" />
            <p v-else class="status-text">暂无分类借出数据。</p>
          </section>
        </div>
      </template>
    </template>
  </section>
</template>

<style scoped>
.analysis-band { border-bottom: 1px solid var(--line); background: var(--soft); }
.analysis-head { align-items: center; min-height: 76px; padding-block: 12px; }
.analysis-head .library-section-head { margin-bottom: 0; }
.analysis-content { min-height: 230px; padding-block: 20px 44px; }
.analysis-metrics { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0; border-top: 2px solid var(--blue); }
.analysis-metrics > div { padding-inline: 14px; }
.analysis-metrics > div + div { border-left: 1px solid var(--line); }
.analysis-metrics dd { color: var(--blue); }
.analysis-metrics > div + div dd { color: var(--green); }
.analysis-section h2 { margin-bottom: 10px; }
.analysis-split { border-top: 1px solid var(--line); margin-top: 15px; }
</style>
