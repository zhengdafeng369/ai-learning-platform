<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { init, use } from 'echarts/core'
import type { ECharts } from 'echarts/core'
import { RadarChart } from 'echarts/charts'
import { RadarComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([RadarChart, RadarComponent, CanvasRenderer])

const props = defineProps<{ axes: { name: string; rate: number }[] }>()
const element = ref<HTMLElement>()
let chart: ECharts | undefined
let observer: ResizeObserver | undefined

function render() {
  chart?.setOption({
    color: ['#0e7490'],
    radar: {
      indicator: props.axes.map(axis => ({ name: axis.name, max: 100 })),
      radius: '62%',
      splitNumber: 4,
      axisLine: { lineStyle: { color: '#e4ebf1' } },
      splitLine: { lineStyle: { color: '#e4ebf1' } },
      splitArea: { areaStyle: { color: ['#fbfdfd', '#f4f9fa'] } },
      axisName: { color: '#52616b', width: 96, overflow: 'truncate' }
    },
    series: [{
      type: 'radar',
      symbol: 'circle',
      symbolSize: 4,
      lineStyle: { width: 2 },
      data: [{ value: props.axes.map(axis => axis.rate) }],
      areaStyle: { opacity: 0.16 }
    }]
  }, { notMerge: true })
}

onMounted(() => {
  if (!element.value) return
  chart = init(element.value)
  render()
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(element.value)
})
watch(() => props.axes, render)
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>

<template>
  <div ref="element" class="study-radar" aria-hidden="true" />
</template>

<style scoped>
.study-radar { width: 100%; height: 280px; }
</style>
