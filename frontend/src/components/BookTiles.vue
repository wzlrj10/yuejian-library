<script setup>
import { reactive } from "vue";
import { RouterLink } from "vue-router";
import { coverPath } from "../api";
import Icon from "./Icon.vue";
defineProps({ items: { type: Array, required: true }, heading: { type: String, default: "h2" }, shelf: Boolean, linkTo: Function });
const failed = reactive(new Set());
</script>

<template>
  <div v-if="items.length" class="books" :class="{ 'with-notes': $slots.notes, 'book-shelf': shelf }">
    <component v-for="(book, index) in items" :key="book.bookId ?? book.id" class="book" :class="{ 'book-inactive': book.archived }"
      :is="book.archived ? 'article' : RouterLink" v-bind="book.archived ? {} : { to: linkTo ? linkTo(book) : `/catalog/${book.bookId ?? book.id}` }">
      <span class="book-art" :data-tone="shelf ? index % 4 : undefined" aria-hidden="true">
        <span class="cover" :class="{ 'cover-image': coverPath(book) && !failed.has(book) }"><img v-if="coverPath(book) && !failed.has(book)" :src="coverPath(book)" loading="lazy" alt="" @error="failed.add(book)"><Icon v-else name="book-open" /></span>
      </span>
      <div class="book-record"><component :is="heading">{{ book.title }}</component>
        <p class="meta">{{ book.author }}{{ book.shelfLocation ? ` · ${book.shelfLocation}` : "" }}</p>
        <p class="availability" :class="{ empty: !book.stockAvailable }">{{ book.archived ? "已下架" : book.stockAvailable ? `可借 ${book.stockAvailable} 册` : "暂无可借" }}</p>
        <p v-if="book.note" class="meta">{{ book.note }}</p>
        <p v-if="book.source === 'POPULAR'" class="meta">近 30 天借阅 {{ book.borrowCount }} 次</p>
        <slot name="notes" :book="book" />
      </div>
    </component>
  </div>
  <p v-else class="placeholder">暂无符合条件的图书。</p>
</template>

<style scoped>
.book-shelf { gap: 16px; }
.book-shelf .book {
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: auto 1fr;
  align-items: start;
  gap: 0;
  padding: 0;
  background: var(--white);
  overflow: hidden;
}
.book-shelf .book-art {
  --paper: #e8edfb;
  --imprint: #2b4899;
  display: grid;
  place-items: center;
  height: 140px;
  background: var(--paper);
}
.book-shelf .book-art[data-tone="1"] { --paper: #e4efec; --imprint: #23604c; }
.book-shelf .book-art[data-tone="2"] { --paper: #f3ebe0; --imprint: #774b2a; }
.book-shelf .book-art[data-tone="3"] { --paper: #f2e9ec; --imprint: #793d55; }
.book-shelf .cover {
  width: 74px;
  color: var(--imprint);
  background: var(--paper);
  border-color: currentColor;
  box-shadow: 3px 4px 0 #ffffff95;
}
.book-shelf .cover-image {
  width: 100%;
  height: 140px;
  aspect-ratio: auto;
  border: 0;
  box-shadow: none;
}
.book-shelf .cover-image img { height: 140px; padding: 9px; object-fit: contain; }
.book-shelf .book-record { display: grid; gap: 4px; padding: 13px 15px 15px; }
.book-shelf .book-record h3 { font: 700 19px/1.4 var(--library-serif); }
.book-shelf .book:hover h3 { color: var(--blue); }
.book-inactive:hover { border-color: var(--line); }
</style>
