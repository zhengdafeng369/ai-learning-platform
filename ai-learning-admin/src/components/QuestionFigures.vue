<script setup lang="ts">
import { ref, watch } from 'vue'
import { practiceQuestionCrop } from '@/api/exam'

const props = defineProps<{ practiceId: string; questionId: string; count: number; hasCrop: boolean; table?: boolean; originalOnly?: boolean }>()
const images = ref<string[]>([])
const failed = ref(0)
const loading = ref(false)
const usingCrop = ref(false)

watch(() => [props.practiceId, props.questionId, props.count, props.hasCrop] as const, ([practice, question, count, hasCrop], _, onCleanup) => {
  const controller = new AbortController()
  const urls: string[] = []
  images.value = []
  failed.value = 0
  loading.value = true
  usingCrop.value = false
  onCleanup(() => {
    controller.abort()
    urls.forEach(url => URL.revokeObjectURL(url))
  })
  async function load() {
    const results = await Promise.allSettled(Array.from({ length: count }, (_, index) =>
      practiceQuestionCrop(practice, question, index, controller.signal)
    ))
    if (controller.signal.aborted) return
    urls.push(...results.flatMap(result => result.status === 'fulfilled' ? [URL.createObjectURL(result.value)] : []))
    images.value = [...urls]
    failed.value = count - images.value.length
    if (!images.value.length && hasCrop) {
      try {
        const crop = await practiceQuestionCrop(practice, question, undefined, controller.signal)
        if (controller.signal.aborted) return
        urls.push(URL.createObjectURL(crop))
        images.value = [...urls]
        usingCrop.value = true
      } catch {
        // The original question crop may also have expired.
      }
    }
    if (!controller.signal.aborted) loading.value = false
  }
  void load()
}, { immediate: true })
</script>

<template>
  <figure class="question-figures" :class="{ 'question-table': table || originalOnly }" v-loading="loading">
    <figcaption>{{ usingCrop ? "原卷题目切片" : table ? "原题图表" : "题目配图" }}</figcaption>
    <div class="figure-list">
      <el-image v-for="(image, index) in images" :key="image" :src="image"
        :alt="`配图 ${index + 1}`" :preview-src-list="images" :initial-index="index" preview-teleported />
    </div>
    <span v-if="!loading && !images.length">原卷图表暂不可用。</span>
    <span v-else-if="usingCrop && !originalOnly">未定位到独立配图，请在切片中查看。</span>
    <span v-else-if="failed && !originalOnly">{{ failed }} 张配图无法加载</span>
  </figure>
</template>

<style scoped>
.question-figures { margin: 0 0 16px; }
.question-figures figcaption { font-weight: 600; margin-bottom: 8px; }
.figure-list { display: flex; flex-wrap: wrap; gap: 12px; align-items: start; }
.figure-list :deep(img) { display: block; width: auto; max-width: min(100%, 440px); max-height: 320px; object-fit: contain; cursor: zoom-in; }
.question-table .figure-list :deep(img) { max-width: min(100%, 850px); max-height: none; }
</style>
