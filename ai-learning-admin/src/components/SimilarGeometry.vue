<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, useId } from 'vue'
import JXG from 'jsxgraph'
import type { ExerciseShape } from '@/api/similarExercise'

const props = defineProps<{ shape: ExerciseShape }>()
const container = ref<HTMLDivElement>()
const boardId = useId()
let board: ReturnType<typeof JXG.JSXGraph.initBoard> | undefined

onMounted(() => {
  if (!container.value) return

  const { type, points, lengthA, lengthB } = props.shape
  const span = Math.max(lengthA, lengthB)
  const scale = type === 'circle' ? 1.35 : 1.7
  board = JXG.JSXGraph.initBoard(boardId, {
    boundingbox: [-span * scale, span * scale, span * scale, -span * scale],
    keepAspectRatio: true,
    showCopyright: false,
    showNavigation: false,
    pan: { enabled: false },
    zoom: { wheel: false }
  })
  const graph = board
  const style = { strokeColor: '#165996', fillColor: '#fff', size: 4 }
  const hidden = { visible: false, name: '' }
  const fixed = { ...style, fixed: true }
  const segment = (first: JXG.Point, second: JXG.Point, color = '#165996') =>
    graph.create('segment', [first, second], { strokeColor: color, strokeWidth: 2, fixed: true })

  if (type === 'parallelogram') {
    const [j, k, l, m] = points.slice(0, 4).map(p =>
      graph.create('point', [p.x, p.y], { ...fixed, name: p.id }))
    const item = points[4]!
    const side = segment(k!, l!)
    const n = graph.create('glider', [item.x, item.y, side], { ...fixed, name: item.id })
    segment(j!, k!)
    segment(l!, m!)
    segment(m!, j!)
    segment(j!, n)
    return
  }

  if (type === 'rectangle') {
    for (const [from, to, label] of [
      [[0, 0], [1, 0], 'x'],
      [[0, 0], [0, 1], 'y']
    ] as const) {
      graph.create('axis', [from, to], {
        name: label, withLabel: true, strokeColor: '#617986', ticks: { visible: false }
      })
    }
    const original = points.map(p => graph.create('point', [p.x, p.y], { ...fixed, name: p.id }))
    const originalCenter = graph.create('midpoint', [original[0], original[2]], { ...fixed, name: 'P' })
    const guide = graph.create('segment', [[-lengthA / 2, lengthB + 1], [0, lengthB + 1]], {
      ...hidden, point1: hidden, point2: hidden
    })
    const slider = graph.create('glider', [0, lengthB + 1, guide], { ...style, name: '拖动', strokeColor: '#a64d15' })
    const translated = points.map(p => graph.create('point', [
      () => p.x + slider.X(), p.y
    ], { ...fixed, name: p.id + '′', strokeColor: '#a64d15', visible: () => slider.X() < -0.01 }))
    const movedCenter = graph.create('midpoint', [translated[0], translated[2]], {
      ...fixed, name: 'P′', strokeColor: '#a64d15', visible: () => slider.X() < -0.01
    })
    for (const [index, point] of original.entries()) {
      segment(point, original[(index + 1) % 4])
      graph.create('segment', [translated[index], translated[(index + 1) % 4]], {
        strokeColor: '#a64d15', strokeWidth: 2, visible: () => slider.X() < -0.01
      })
    }
    segment(original[0]!, original[2]!)
    segment(original[1]!, original[3]!)
    graph.create('segment', [originalCenter, movedCenter], {
      strokeColor: '#a64d15', dash: 2, visible: () => slider.X() < -0.01
    })
    return
  }

  const first = points[0]!
  const second = points[1]!
  if (type === 'circle') {
    const center = graph.create('point', [first.x, first.y], { ...style, name: first.id })
    const circle = graph.create('circle', [center, lengthA], { strokeColor: '#165996', fixed: true })
    const edge = graph.create('glider', [second.x, second.y, circle], { ...style, name: second.id })
    segment(center, edge)
    return
  }

  const third = points[2]!
  if (type === 'right') {
    const a = graph.create('point', [first.x, first.y], { ...style, name: first.id })
    const ring = graph.create('circle', [a, lengthA], hidden)
    const b = graph.create('glider', [second.x, second.y, ring], { ...style, name: second.id })
    const c = graph.create('point', [
      () => a.X() - (b.Y() - a.Y()) * lengthB / lengthA,
      () => a.Y() + (b.X() - a.X()) * lengthB / lengthA
    ], { ...fixed, name: third.id })
    segment(a, b)
    segment(a, c)
    segment(b, c)
    graph.create('angle', [b, a, c], { name: '', withLabel: false, radius: Math.min(lengthA, lengthB) / 5 })
    return
  }

  const b = graph.create('point', [second.x, second.y], { ...fixed, name: second.id })
  const c = graph.create('point', [third.x, third.y], { ...fixed, name: third.id })
  const guide = graph.create('line', [[0, first.y], [lengthA, first.y]], {
    ...hidden, point1: hidden, point2: hidden
  })
  const a = graph.create('glider', [first.x, first.y, guide], { ...style, name: first.id })
  const d = graph.create('midpoint', [a, b], { ...fixed, name: 'D' })
  const e = graph.create('midpoint', [a, c], { ...fixed, name: 'E' })
  segment(a, b)
  segment(a, c)
  segment(b, c)
  segment(d, e, '#a64d15')
})

onBeforeUnmount(() => {
  if (board) JXG.JSXGraph.freeBoard(board)
})
</script>

<template>
  <div class="similar-figure">
    <div ref="container" :id="boardId" class="jxgbox similar-board" aria-label="交互几何图" />
    <small v-if="shape.type === 'parallelogram'">按题目要求在纸上完成尺规作图。</small>
    <small v-else>拖动图中的活动点，观察图形变化。</small>
  </div>
</template>

<style scoped>
.similar-figure { margin-block: 12px; min-width: 0; max-width: 100%; }
.similar-board {
  position: relative;
  overflow: hidden;
  touch-action: none;
  width: 100%;
  box-sizing: border-box;
  height: clamp(220px, 55vw, 320px);
  border: 1px solid #d9e5ed;
  border-radius: 8px;
  background: #f7fafc;
}
.similar-figure small { color: var(--el-text-color-secondary); }
</style>
