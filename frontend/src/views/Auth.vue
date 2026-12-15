<script setup>
import { computed, nextTick, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, confirmedPassword, destination, roleNames, safeNext, session, setAccount } from "../api";
import { brandDescription, brandName } from "../brand";
import Icon from "../components/Icon.vue";
import PasswordField from "../components/PasswordField.vue";

const route = useRoute();
const router = useRouter();
const profile = route.path === "/profile";
const register = session.registration && route.query.mode === "register";
const next = safeNext(route.query.next);
const target = destination(new URL(next || "/", location.origin).pathname);
const swap = { path: "/login", query: { ...(next && { next }), ...(!register && { mode: "register" }) } };
const heading = computed(() => profile ? "个人中心" : register ? "学生注册" : "读者登录");
const introduction = target
  ? `${register ? "注册" : "登录"}后进入「${target[1]}」`
  : register ? "使用学号创建你的图书馆账号。" : "使用学号或图书馆账号登录。";
const notice = ref(profile ? "" : session.notice);
if (!profile) session.notice = "";
const busy = ref(false);
const error = ref("");
const feedback = ref(null);

async function submit(event) {
  if (busy.value) return;
  const form = event.currentTarget;
  const formData = new FormData(form);
  const values = Object.fromEntries(formData);
  busy.value = true;
  error.value = "";
  try {
    if (profile) {
      await api("/api/auth/password", { method: "PUT", body: {
        currentPassword: values.currentPassword, newPassword: confirmedPassword(values),
      } });
      await signInAgain("密码已修改，请使用新密码重新登录。");
    } else {
      const body = register ? { loginName: values.username, displayName: values.displayName, password: values.password } : new URLSearchParams(formData);
      if (target) {
        if (register) body.destination = target[2];
        else body.set("destination", target[2]);
      }
      const result = await api(`/api/auth/${register ? "register" : "login"}`, { method: "POST", body });
      setAccount(result.account);
      await router.replace(next || result.nextPath);
    }
  } catch (failure) {
    if (profile && failure.status === 401) return signInAgain("登录已失效，请重新登录。");
    error.value = failure.message;
    await nextTick();
    (failure.code === "CURRENT_PASSWORD_INCORRECT" ? form.elements.currentPassword : feedback.value)?.focus();
  } finally {
    busy.value = false;
  }
}
function signInAgain(message) {
  session.notice = message;
  setAccount(null);
  return router.replace({ path: "/login", query: { next: "/profile" } });
}
</script>

<template>
  <template v-if="profile && session.account">
    <div class="page-head"><p class="folio">Library Account</p><h1>{{ heading }}</h1></div>
    <div class="profile-grid">
      <section class="profile-section"><h2>账号资料</h2>
        <dl class="profile-facts">
          <div><dt>姓名</dt><dd>{{ session.account.displayName }}</dd></div>
          <div><dt>账号</dt><dd>{{ session.account.loginName }}</dd></div>
          <div><dt>角色</dt><dd>{{ roleNames[session.account.role] }}</dd></div>
        </dl>
      </section>
      <section class="profile-section"><h2>修改密码</h2>
        <form id="profile-password" @submit.prevent="submit">
          <input type="text" name="username" hidden autocomplete="username" :value="session.account.loginName">
          <PasswordField name="currentPassword" label="原密码" autocomplete="current-password" description="password-feedback" />
          <PasswordField name="newPassword" label="新密码" autocomplete="new-password" description="password-rule" :minlength="10" />
          <p id="password-rule" class="meta">至少 10 个字符，最多 72 字节。</p>
          <PasswordField name="confirmPassword" label="确认新密码" autocomplete="new-password" :minlength="10" />
          <p id="password-feedback" ref="feedback" class="feedback" role="alert" tabindex="-1">{{ error }}</p>
          <button class="btn primary" type="submit" :disabled="busy">保存新密码</button>
        </form>
      </section>
    </div>
  </template>
  <section v-else-if="!profile" class="auth-page" aria-labelledby="auth-heading">
    <div class="wrap auth-wrap">
      <div class="auth-topline">
        <RouterLink class="back" to="/"><Icon name="arrow-left" />返回首页</RouterLink>
      </div>
      <div class="auth-layout">
        <div class="auth-plate">
          <img class="auth-art" src="/assets/library-hero.webp" alt="" width="1700" height="900" fetchpriority="high">
          <div class="auth-plate-copy">
            <p class="folio">{{ brandName }} · {{ brandDescription }}</p>
            <p class="auth-plate-title">在书页之间，<br>读到更大的世界。</p>
          </div>
          <div class="auth-plate-caption">
            <span>建筑版画 · 局部</span>
          </div>
        </div>

        <div class="auth-side">
          <div class="auth-form">
            <header class="auth-form-head">
              <div>
                <h1 id="auth-heading">{{ heading }}</h1>
              </div>
              <span class="auth-mark"><Icon name="book-open" /></span>
            </header>
            <p class="auth-intro">{{ introduction }}</p>
            <div v-if="notice" class="notice" role="status">{{ notice }}</div>

            <form id="auth-form" @submit.prevent="submit">
              <div class="field">
                <label for="auth-username">{{ register ? "学号" : "账号" }}</label>
                <input id="auth-username" name="username" required :maxlength="register ? 20 : 40" autocomplete="username"
                  :placeholder="register ? '请输入 6 至 20 位学号' : '请输入学号或账号'"
                  :inputmode="register ? 'numeric' : undefined" :pattern="register ? '[0-9]{6,20}' : undefined">
              </div>
              <label v-if="register">姓名<input name="displayName" required maxlength="80" autocomplete="name"></label>
              <div>
                <PasswordField name="password" label="密码" :autocomplete="register ? 'new-password' : 'current-password'"
                  :minlength="register ? 10 : undefined" :description="register ? 'auth-password-rule' : undefined"
                  :placeholder="register ? '请设置密码' : '请输入密码'" />
                <p v-if="register" id="auth-password-rule" class="auth-field-hint">至少 10 个字符，最多 72 字节。</p>
              </div>
              <p ref="feedback" class="feedback" role="alert" tabindex="-1">{{ error }}</p>
              <button class="btn primary auth-submit" type="submit" :disabled="busy" :aria-busy="busy">
                {{ busy ? (register ? "正在注册…" : "正在登录…") : (register ? "创建账号" : "登录") }}
                <Icon v-if="!busy" name="arrow-right" />
              </button>
            </form>

            <div class="auth-help">
              <template v-if="session.registration">
                <span>{{ register ? "已有账号？" : "还没有账号？" }}</span>
                <RouterLink class="auth-swap" :to="swap">{{ register ? "返回登录" : "学生注册" }}<Icon name="arrow-up-right" /></RouterLink>
              </template>
              <p v-else>忘记密码？请联系图书馆工作人员。</p>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped src="./auth.css"></style>
