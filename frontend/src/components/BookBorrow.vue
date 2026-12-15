<script setup>
import { nextTick, onMounted, onUnmounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, setAccount, stamp } from "../api";
import DeskDialog from "./DeskDialog.vue";
import Icon from "./Icon.vue";

const props = defineProps({ book: { type: Object, required: true } });
const emit = defineEmits(["refresh"]);
const route = useRoute();
const router = useRouter();
const loan = ref(null);
const checking = ref(true);
const borrowed = ref(false);
const open = ref(false);
const status = ref(null);
let checkoutRequestId;
let active = true;
onUnmounted(() => { active = false; });

function signIn() {
  if (!active) return;
  const next = route.fullPath;
  setAccount(null);
  void router.replace({ path: "/login", query: { next } });
}

async function loadStatus() {
  try {
    const result = await api("/api/me/loans/current/" + props.book.id);
    if (active) loan.value = result;
  } catch (failure) {
    if (failure.status === 401) signIn();
  } finally {
    checking.value = false;
  }
}
onMounted(loadStatus);

function confirm() {
  if (checking.value || loan.value || !props.book.stockAvailable) return;
  checkoutRequestId ??= crypto.randomUUID();
  open.value = true;
}

async function save() {
  try {
    return await api("/api/me/loans", { method: "POST", body: { bookId: props.book.id, checkoutRequestId } });
  } catch (failure) {
    if (failure.status === 401) signIn();
    if (failure.code === "NO_STOCK" || failure.code === "BOOK_ARCHIVED") emit("refresh");
    if (failure.code === "ALREADY_BORROWED") void loadStatus();
    throw failure;
  }
}

async function saved(_, result) {
  borrowed.value = result.state !== "RETURNED";
  loan.value = borrowed.value ? result : null;
  checkoutRequestId = undefined;
  emit("refresh");
  await nextTick();
  status.value?.focus();
}
</script>

<template>
  <div class="book-borrow" :aria-busy="checking">
    <template v-if="loan">
      <div ref="status" role="status" tabindex="-1">
        <p :class="loan.state === 'OVERDUE' ? 'feedback' : 'published'">
          {{ loan.state === 'OVERDUE' ? '本书已逾期' : borrowed ? '借阅成功' : '本书已借阅' }}
        </p>
        <p class="meta">应还日期：{{ stamp(loan.dueAt) }}</p>
      </div>
      <RouterLink class="btn quiet" to="/loans">我的借阅<Icon name="arrow-up-right" /></RouterLink>
    </template>
    <button v-else class="btn primary" type="button" :disabled="checking || !book.stockAvailable" @click="confirm">
      <Icon name="book-open" />{{ checking ? '查询中…' : book.stockAvailable ? '借阅' : '暂无可借' }}
    </button>
  </div>
  <DeskDialog v-if="open" :model="{
    title: '确认借阅', text: '确认已取到实体书后，登记借阅《' + book.title + '》。借期从确认时开始。',
    fields: [], submit: '确认借阅', save,
  }" @closed="open = false" @saved="saved" />
</template>
