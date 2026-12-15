<script setup>
import { nextTick, onMounted, ref } from "vue";
import Icon from "./Icon.vue";
import PasswordField from "./PasswordField.vue";
const props = defineProps({ model: { type: Object, required: true } });
const emit = defineEmits(["closed", "saved"]);
const dialog = ref(null);
const feedback = ref(null);
const error = ref("");
const busy = ref(false);
onMounted(() => dialog.value.showModal());

async function submit(event) {
  if (!props.model.save || busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const result = await props.model.save(Object.fromEntries(new FormData(event.currentTarget, event.submitter)));
    emit("saved", props.model, result);
    dialog.value.close();
  } catch (failure) {
    error.value = failure.message;
    await nextTick();
    feedback.value?.focus();
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="dialog-title" @close="emit('closed')" @cancel="busy && $event.preventDefault()">
    <div class="dialog-head"><h2 id="dialog-title">{{ model.title }}</h2>
      <button class="icon-btn" type="button" aria-label="关闭" title="关闭" :disabled="busy" @click="dialog.close()"><Icon name="x" /></button>
    </div>
    <p v-if="model.text" class="notice">{{ model.text }}</p>
    <form class="dialog-form" @submit.prevent="submit">
      <template v-for="field in model.fields" :key="field.name">
        <PasswordField v-if="field.type === 'password'" :name="field.name" :label="field.label" :minlength="10" autocomplete="new-password" :wide="field.wide" />
        <label v-else :class="{ wide: field.wide }">{{ field.label }}
          <select v-if="field.options" :name="field.name" :value="model.defaults[field.name] ?? field.options[0][0]" required>
            <option v-for="[value, label] in field.options" :key="value" :value="value">{{ label }}</option>
          </select>
          <textarea v-else-if="field.type === 'textarea'" :name="field.name" :value="model.defaults[field.name] ?? ''" rows="3" v-bind="field.attrs" />
          <input v-else :name="field.name" :type="field.type || 'text'" :value="model.defaults[field.name] ?? ''" v-bind="field.attrs">
        </label>
      </template>
      <p ref="feedback" class="feedback" role="alert" tabindex="-1">{{ error }}</p>
      <div class="actions">
        <button v-if="model.alternate" type="submit" class="btn quiet" name="published" value="false" :disabled="busy">{{ model.alternate }}</button>
        <button v-if="model.save" type="submit" class="btn primary" :name="model.alternate ? 'published' : undefined" value="true" :disabled="busy">
          {{ model.submit || (model.fields.length ? "保存" : "确认") }}
        </button>
        <button type="button" class="btn quiet" :disabled="busy" @click="dialog.close()">{{ model.save ? "取消" : "关闭" }}</button>
      </div>
    </form>
  </dialog>
</template>
