<script setup>
defineProps({
  title: { type: String, required: true },
  folio: { type: String, required: true },
  plate: { type: String, required: true },
});

const plates = {
  discovery: "/assets/plate-discover.webp",
  circulation: "/assets/library-hero.webp",
  picks: "/assets/plate-picks.webp",
  bulletin: "/assets/library-plate.webp",
};
</script>

<template>
  <header class="library-banner" :data-plate="plate">
    <img class="banner-plate" :src="plates[plate]" alt="" decoding="async">
    <div class="wrap banner-inner">
      <p class="folio">{{ folio }}</p>
      <h1>{{ title }}</h1>
      <div v-if="$slots.default" class="banner-meta"><slot /></div>
    </div>
  </header>
</template>

<style scoped>
.library-banner {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  background: #1035ee;
  color: var(--white);
}

.banner-plate {
  position: absolute;
  z-index: -1;
  inset: 0 0 0 auto;
  width: min(69%, 1240px);
  height: 100%;
  object-fit: cover;
  object-position: center 44%;
  mask-image: linear-gradient(to right, transparent 6%, #000 52%);
}

[data-plate="circulation"] .banner-plate { object-position: right 32%; }
[data-plate="picks"] .banner-plate { object-position: center 54%; }
[data-plate="bulletin"] .banner-plate { object-position: center 64%; }

.banner-inner {
  display: grid;
  align-content: center;
  justify-items: start;
  min-height: 202px;
  padding-block: 29px;
  gap: 10px;
}

.banner-inner h1 {
  max-width: min(100%, 16em);
  font: 760 46px/1.2 var(--library-serif);
  overflow-wrap: anywhere;
}

.banner-meta { color: #f0f3ff; font-size: 14px; }

.library-banner.article-banner h1 { max-width: 17em; font-size: 38px; }
.library-banner.article-banner .banner-plate { opacity: .48; }

@media (max-width: 760px) {
  .banner-plate { opacity: .52; }
  .banner-inner h1 { font-size: 38px; }
  .library-banner.article-banner h1 { font-size: 32px; }
}
</style>
