<script setup>
import { computed, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, navigation, roleHome, session, setAccount } from "./api";
import { brandDescription, brandName } from "./brand";
import Icon from "./components/Icon.vue";

const route = useRoute();
const router = useRouter();
const dashboard = computed(() => roleHome[session.account?.role]);
const busy = ref(false);
const logoutError = ref("");
async function logout() {
  busy.value = true;
  logoutError.value = "";
  try {
    await api("/api/auth/logout", { method: "POST" });
    setAccount(null);
    await router.push("/");
  } catch (error) {
    logoutError.value = error.message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <a class="skip" href="#main">跳到正文</a>
  <header id="header">
    <div class="nav wrap">
      <RouterLink class="brand" to="/" :aria-label="`${brandName}首页`">
        <Icon name="book-open" /><span>{{ brandName }}</span>
      </RouterLink>
      <nav class="nav-links" aria-label="主导航">
        <RouterLink v-for="[url, name] in navigation" :key="url" :to="url"
          :aria-current="route.path === url || route.path.startsWith(`${url}/`) ? 'page' : undefined">{{ name }}</RouterLink>
      </nav>
      <div class="nav-actions">
        <template v-if="dashboard">
          <RouterLink class="dashboard-link" :to="dashboard[0]">{{ dashboard[1] }}</RouterLink>
          <RouterLink class="profile-link" to="/profile"><Icon name="user-round" />个人中心</RouterLink>
          <button class="icon-btn" :disabled="busy" :title="logoutError || '退出登录'" aria-label="退出登录" @click="logout"><Icon name="log-out" /></button>
        </template>
        <RouterLink v-else class="btn" :class="route.path === '/' ? 'white' : 'primary'" to="/login">登录</RouterLink>
      </div>
    </div>
  </header>
  <main id="main" :class="route.meta.wide ? '' : 'wrap screen'" tabindex="-1">
    <RouterView v-slot="{ Component, route: current }"><component :is="Component" :key="['catalog', 'recommendations'].includes(current.name) ? current.path : current.path + JSON.stringify(current.query)" /></RouterView>
  </main>
  <footer v-if="route.name !== 'recommendations'" id="footer">
    <div class="wrap footer-grid">
      <section>
        <RouterLink class="brand" to="/" :aria-label="`${brandName}首页`">
          <Icon name="book-open" /><span>{{ brandName }}</span>
        </RouterLink>
        <p class="meta">{{ brandDescription }}</p>
      </section>
      <section><strong>阅读</strong><RouterLink to="/catalog">馆藏检索</RouterLink><RouterLink to="/daily-picks">今日推荐</RouterLink></section>
      <section><strong>到馆</strong><RouterLink to="/announcements">图书馆公告</RouterLink><RouterLink :to="dashboard?.[0] || '/login'">{{ dashboard?.[1] || "读者登录" }}</RouterLink></section>
    </div>
    <p class="wrap credit">版画：<a href="https://www.rijksmuseum.nl/en/collection/object/Bibliotheek-in-de-Villa-Adriana-te-Tivoli--f8cd44145e89a121a065b1190d2f22e6" target="_blank" rel="noopener noreferrer">Rijksmuseum 馆藏</a> · 钴蓝套色</p>
  </footer>
</template>
