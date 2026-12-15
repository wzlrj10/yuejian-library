<script setup>
import Icon from "./Icon.vue";
defineProps({ table: { type: Object, required: true } });
const emit = defineEmits(["action"]);
</script>

<template>
  <div v-if="table.rows.length" class="table-scroll">
    <table><thead><tr><th v-for="column in table.columns" :key="column" scope="col">{{ column }}</th></tr></thead>
      <tbody><tr v-for="row in table.rows" :key="row.id">
        <td v-for="(value, i) in row.cells" :key="i" :class="value === '已发布' ? 'published' : ''">{{ value }}</td>
        <td v-if="table.actions"><div class="desk-row-actions">
          <button v-for="action in row.actions" :key="action.label" class="btn quiet" type="button" @click="emit('action', action)">
            <Icon v-if="action.icon" :name="action.icon" />{{ action.label }}
          </button>
        </div></td>
      </tr></tbody>
    </table>
  </div>
  <p v-else class="placeholder">{{ table.empty || "没有匹配记录。" }}</p>
</template>
