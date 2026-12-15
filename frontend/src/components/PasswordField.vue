<script setup>
import { ref } from "vue";
import Icon from "./Icon.vue";
defineProps({ name: String, label: String, autocomplete: String, minlength: Number, description: String, placeholder: String, wide: Boolean });
const visible = ref(false);
</script>

<template>
  <div class="field" :class="{ wide }">
    <label :for="`pwd-${name}`">{{ label }}</label>
    <div class="password-box">
      <input :id="`pwd-${name}`" :name="name" :type="visible ? 'text' : 'password'" :autocomplete="autocomplete"
        :minlength="minlength" maxlength="72" required :aria-describedby="description" :placeholder="placeholder">
      <button class="icon-btn" type="button" :aria-label="`${visible ? '隐藏' : '显示'}${label}`"
        :title="`${visible ? '隐藏' : '显示'}${label}`" :aria-pressed="visible" @click="visible = !visible">
        <Icon :name="visible ? 'eye-off' : 'eye'" />
      </button>
    </div>
  </div>
</template>
