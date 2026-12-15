<script setup>
defineProps({ name: { type: String, required: true } });
</script>

<template><svg aria-hidden="true"><use :href="`/assets/icons.svg#${name}`" /></svg></template>
