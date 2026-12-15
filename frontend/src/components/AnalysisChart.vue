<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import { init, use } from "echarts/core";
import { BarChart, LineChart } from "echarts/charts";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";

use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

const props = defineProps({ options: { type: Object, required: true }, label: { type: String, required: true } });
const canvas = ref(null);
let chart;
let observer;

function draw() {
  chart?.setOption(props.options, { notMerge: true });
}

onMounted(() => {
  chart = init(canvas.value);
  draw();
  observer = new ResizeObserver(() => chart?.resize());
  observer.observe(canvas.value);
});
watch(() => props.options, draw, { flush: "post" });
onBeforeUnmount(() => {
  observer?.disconnect();
  chart?.dispose();
  chart = undefined;
});
</script>

<template>
  <div ref="canvas" class="analysis-chart" role="img" :aria-label="label"></div>
</template>
