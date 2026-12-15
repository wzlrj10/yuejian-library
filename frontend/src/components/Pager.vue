<script setup>
import { computed } from "vue";
import { useRoute } from "vue-router";
import Icon from "./Icon.vue";
const props = defineProps({ data: { type: Object, required: true } });
const route = useRoute();
const pageLink = page => ({ path: route.path, query: { ...route.query, page } });
const pages = computed(() => {
  const { page, totalPages } = props.data;
  const current = Math.min(page, totalPages - 1);
  const indices = [...new Set([0, current - 1, current, current + 1, totalPages - 1])]
    .filter(index => index >= 0 && index < totalPages).sort((a, b) => a - b);
  return indices.flatMap((index, i) => {
    const gap = index - indices[i - 1];
    return gap > 2 ? ['gap-' + index, index] : gap === 2 ? [index - 1, index] : [index];
  });
});
</script>

<template>
  <nav v-if="data.totalPages > 1 || (data.totalPages === 1 && data.page > 0)" class="pagination" aria-label="分页">
    <RouterLink v-if="data.page > 0" class="btn quiet page-arrow" :to="pageLink(Math.min(data.page - 1, data.totalPages - 1))" aria-current-value="false"
      aria-label="上一页" title="上一页"><Icon name="arrow-left" /></RouterLink>
    <button v-else class="btn quiet page-arrow" type="button" disabled aria-label="上一页"><Icon name="arrow-left" /></button>
    <template v-for="entry in pages" :key="entry">
      <span v-if="typeof entry === 'string'" class="page-gap" aria-hidden="true">…</span>
      <span v-else-if="entry === data.page" class="btn primary page-number" aria-current="page" :aria-label="'第 ' + (entry + 1) + ' 页'">{{ entry + 1 }}</span>
      <RouterLink v-else class="btn quiet page-number" :to="pageLink(entry)" aria-current-value="false" :aria-label="'第 ' + (entry + 1) + ' 页'">{{ entry + 1 }}</RouterLink>
    </template>
    <RouterLink v-if="data.hasNext" class="btn quiet page-arrow" :to="pageLink(data.page + 1)" aria-current-value="false"
      aria-label="下一页" title="下一页"><Icon name="arrow-right" /></RouterLink>
    <button v-else class="btn quiet page-arrow" type="button" disabled aria-label="下一页"><Icon name="arrow-right" /></button>
  </nav>
</template>
