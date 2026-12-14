<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { init, use } from 'echarts/core'
import type { ECharts } from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

const props = defineProps<{
  weeks: { label: string; overall: number | null; subject: number | null }[]
  subjectName?: string
}>()
const element = ref<HTMLElement>()
let chart: ECharts | undefined
let observer: ResizeObserver | undefined

function render() {
  const series: Record<string, unknown>[] = [{
    name: '整体正确率',
    type: 'line',
    smooth: true,
    connectNulls: true,
    data: props.weeks.map(week => week.overall),
    lineStyle: { width: 2 },
    symbolSize: 6,
  }]
  if (props.subjectName) {
    series.push({
      name: props.subjectName,
      type: 'line',
      smooth: true,
      connectNulls: true,
      data: props.weeks.map(week => week.subject),
      lineStyle: { width: 2, type: 'dashed' },
      symbolSize: 5,
    })
  }
  chart?.setOption({
    color: ['#0e7490', '#f59e0b'],
    tooltip: { trigger: 'axis', valueFormatter: (value: number | null) => value == null ? '—' : `${value}%` },
    legend: { bottom: 0, itemHeight: 8, itemGap: 16, textStyle: { color: '#52616b', fontSize: 12 } },
    grid: { left: 42, right: 18, top: 20, bottom: 48 },
    xAxis: {
      type: 'category',
      data: props.weeks.map(week => week.label),
      axisLabel: { color: '#64748b' },
      axisLine: { lineStyle: { color: '#e4ebf1' } },
      axisTick: { show: false },
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: 100,
      axisLabel: { formatter: '{value}%', color: '#64748b' },
      splitLine: { lineStyle: { color: '#eef2f6' } },
    },
    series,
  }, { notMerge: true })
}

onMounted(() => {
  if (!element.value) return
  chart = init(element.value)
  render()
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(element.value)
})
watch(() => props.weeks, render, { deep: true })
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>

<template>
  <div ref="element" class="study-trend" aria-hidden="true" />
</template>

<style scoped>
.study-trend { width: 100%; height: 280px; }
</style>
