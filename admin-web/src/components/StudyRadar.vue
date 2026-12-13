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
    color: ['#27634e'],
    radar: {
      indicator: props.axes.map(axis => ({ name: axis.name, max: 100 })),
      radius: '62%',
      splitNumber: 4,
      axisName: { color: '#36534a', width: 92, overflow: 'truncate' }
    },
    series: [{ type: 'radar', data: [{ value: props.axes.map(axis => axis.rate) }], areaStyle: { opacity: 0.18 } }]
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
.study-radar { width: 100%; height: 300px; }
</style>
