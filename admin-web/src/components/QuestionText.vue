<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { practiceQuestionCrop } from '@/api/exam'
import MathText from './MathText.vue'

const props = defineProps<{ content: string; chemistry?: boolean; practiceId?: string; questionId?: string; hasCrop?: boolean }>()

const isChemistry = computed(() => props.chemistry || /化学方程式|化学平衡|平衡转化率|反应速率|mol\s*[·⋅・]?\s*L|[⇌]|\((?:aq|g)\)\s*[+→]/.test(props.content))

const marker = /\[\[(structure|figure):(\d{1,3})\]\]/g
const sources = ref<Record<string, string>>({})
const figures = computed(() => [...new Set([...props.content.matchAll(marker)].map(match => `${match[1]}:${match[2]}`))])
watch(() => [props.practiceId, props.questionId, figures.value] as const, ([practice, question, keys], _, onCleanup) => {
  sources.value = {}
  if (!practice || !question || !keys.length) return
  const controller = new AbortController()
  const urls: string[] = []
  onCleanup(() => { controller.abort(); urls.forEach(url => URL.revokeObjectURL(url)) })
  for (const key of keys) {
    void practiceQuestionCrop(practice, question, Number(key.split(':')[1]), controller.signal).then(blob => {
      if (controller.signal.aborted) return
      const url = URL.createObjectURL(blob)
      urls.push(url)
      sources.value[key] = url
    }).catch(() => { /* Use the original question crop below. */ })
  }
}, { immediate: true })
const parts = (value: string) => {
  const result: { text: string; key?: string; index?: number; kind?: string }[] = []
  let last = 0
  for (const match of value.matchAll(marker)) {
    if ((match.index ?? 0) > last) result.push({ text: value.slice(last, match.index) })
    result.push({ text: '', key: `${match[1]}:${match[2]}`, index: Number(match[2]), kind: match[1] })
    last = (match.index ?? 0) + match[0].length
  }
  if (last < value.length) result.push({ text: value.slice(last) })
  return result
}
const crop = ref('')
watch(() => [props.practiceId, props.questionId] as const, (_, __, onCleanup) => {
  onCleanup(() => { if (crop.value) URL.revokeObjectURL(crop.value); crop.value = '' })
}, { immediate: true })
async function showCrop() {
  if (crop.value || !props.practiceId || !props.questionId) return
  const practice = props.practiceId, question = props.questionId
  try {
    const blob = await practiceQuestionCrop(practice, question)
    if (practice === props.practiceId && question === props.questionId && !crop.value) {
      crop.value = URL.createObjectURL(blob)
    }
  } catch { /* Request layer reports the unavailable crop. */ }
}
const needsOriginal = computed(() => isChemistry.value && props.hasCrop &&
  (figures.value.some(key => !sources.value[key]) ||
    /(?:环|烯|烷|苯|结构简式)[^，。；]{0,12}[（(]\s*[)）]/.test(props.content)))
function cleanAngleBlank(value: string) {
  if (!/[（(]\s*第\s*\d+\s*题\s*[）)]/.test(value)) return value
  const match = /^(.+?则)(?:∠|△|L|∟)\s*([A-Z]{3})\s*的度数为(?=\s|[_＿]|$)/s.exec(value)
  return match ? match[1]!.replace(/(?<![A-Z])[L∟](?=[A-Z]{3}\s*[=＝])/g, '∠') + '∠' + match[2] + '的度数为____' : value
}

const layout = computed(() => {
  const choices = new Map<string, string>()
  let stem = props.content.replace(/^\s*【选项】\s*([A-H])\s*[.．、:：]\s*(.+)$/gm, (_line, label, value) => {
    choices.set(label, value.trim())
    return ''
  }).trim()

  if (choices.size > 0 && choices.size < 4) {
    const markers = [...stem.matchAll(/(?<![A-Za-z])([A-H])\s*[.．:：、]\s*/g)]
    if (markers.length >= 2 && markers.every((m, index) =>
      index === 0 || m[1]!.charCodeAt(0) === markers[index - 1]![1]!.charCodeAt(0) + 1)) {
      markers.forEach((mark, index) => {
        const label = mark[1]!
        if (!choices.has(label)) choices.set(label, stem.slice(mark.index + mark[0].length, markers[index + 1]?.index).trim())
      })
      stem = stem.slice(0, markers[0]!.index).trim()
    }
  }
  if (!choices.size) stem = cleanAngleBlank(stem)
  // OCR can append chart-axis labels and the page footer after this answer blank.
  if (/图\s*[（(]\s*1\s*[）)].*图\s*[（(]\s*2\s*[）)]/s.test(stem)) {
    stem = stem.replace(/(其中正确说法的序号是)\s*(?=[yv]\s*\/)[\s\S]*$/, '$1____')
  }

  // Protect formula delimiters. Skip references such as 如图(1) and 第(3)问.
  const masked = stem.replace(/\$\$[\s\S]*?\$\$|\\\([\s\S]*?\\\)|\\\[[\s\S]*?\\\]|\$[^$\n]*\$/g,
    formula => ' '.repeat(formula.length))
  const breaks: number[] = []
  let expected = 1
  let circled = 0
  let task = 0
  for (const marker of masked.matchAll(/[（(]\s*([1-9])\s*[)）]|[①②③④⑤⑥⑦⑧⑨]|任务([一二三四五六七八九])\s*[：:]/g)) {
    const i = marker.index
    const before = masked.slice(0, i)
    const after = masked.slice(i + marker[0].length)
    if (marker[2]) {
      if (marker[2] === '一二三四五六七八九'[task]) {
        breaks.push(i)
        task++
      }
    } else if (marker[1]) {
      if (Number(marker[1]) !== expected || /(?:图|第|式)\s*$/.test(before) ||
          /^\s*(?:中的|中|所示|问|式|相同|可知|可得|相比|[)）])/.test(after)) continue
      breaks.push(i)
      expected++
      circled = 0
    } else if (expected > 1 && marker[0] === '①②③④⑤⑥⑦⑧⑨'[circled] &&
               /[\s：:；;。.]$/.test(before) && !/^[②③④⑤⑥⑦⑧⑨]/.test(after)) {
      breaks.push(i)
      circled++
    }
  }

  const blocks = [0, ...breaks, stem.length].slice(0, -1)
    .map((start, index) => stem.slice(start, [...breaks, stem.length][index]).trim())
    .filter(Boolean)
  return { blocks, choices: [...choices].sort(([a], [b]) => a.localeCompare(b)) }
})
</script>

<template>
  <div class="question-text">
    <p v-for="(block, index) in layout.blocks" :key="index" class="question-paragraph">
      <template v-for="(part, segment) in parts(block)" :key="segment">
        <MathText v-if="!part.key" :text="part.text" :chemistry="isChemistry" />
        <el-image v-else-if="sources[part.key]"
          :class="part.kind === 'figure' ? 'inline-figure' : 'inline-structure'" :src="sources[part.key]"
          :alt="part.kind === 'figure' ? `配图 ${(part.index ?? 0) + 1}` : `化学结构图 ${(part.index ?? 0) + 1}`"
          :preview-src-list="[sources[part.key]!]" preview-teleported />
        <span v-else>{{ part.kind === 'figure' ? '〔配图见原题〕' : '〔结构图见原题〕' }}</span>
      </template>
    </p>
    <ul v-if="layout.choices.length" class="question-options" aria-label="选项">
      <li v-for="[label, value] in layout.choices" :key="label">
        <strong>{{ label }}.</strong>
        <template v-for="(part, segment) in parts(value)" :key="segment">
          <MathText v-if="!part.key" :text="part.text" :chemistry="isChemistry" />
          <el-image v-else-if="sources[part.key]"
            :class="part.kind === 'figure' ? 'inline-figure' : 'inline-structure'" :src="sources[part.key]"
            :alt="part.kind === 'figure' ? `配图 ${(part.index ?? 0) + 1}` : `化学结构图 ${(part.index ?? 0) + 1}`"
            :preview-src-list="[sources[part.key]!]" preview-teleported />
          <span v-else>{{ part.kind === 'figure' ? '〔配图见原题〕' : '〔结构图见原题〕' }}</span>
        </template>
      </li>
    </ul>
    <el-button v-if="needsOriginal && !crop" link type="primary" @click="showCrop">查看原题结构图</el-button>
    <el-image v-if="crop" class="original-structure" :src="crop" alt="含化学结构图的原题"
      :preview-src-list="[crop]" preview-teleported />
  </div>
</template>

<style scoped>
.inline-structure { height: 3em; max-width: 8em; vertical-align: middle; margin: 0 0.12em; cursor: zoom-in; }
.inline-structure :deep(img) { object-fit: contain; }
.inline-figure { display: block; max-width: min(100%, 460px); max-height: 320px; margin: 8px 0; cursor: zoom-in; }
.inline-figure :deep(img) { object-fit: contain; }
.original-structure { display: block; max-width: 100%; cursor: zoom-in; }
.question-text { margin-bottom: 12px; }
.question-paragraph { margin: 0 0 8px; }
.question-options { list-style: none; padding: 0; margin: 6px 0 0; }
.question-options li { padding: 3px 0; }
</style>
