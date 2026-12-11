<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { originalPracticeImages, originalPracticeImage, type GradingPage } from '@/api/exam'

const practiceId = defineModel<string | null>({ required: true })
const pages = ref<GradingPage[]>([])
const pagesOwner = ref<string | null>(null)
const pageIndex = ref(0)
const imageUrl = ref('')
const listLoading = ref(false)
const imageLoading = ref(false)
const loading = computed(() => listLoading.value || imageLoading.value)
const pageOptions = computed(() => {
  const counts = new Map<number, number>()
  return pages.value.map((page, index) => {
    const type = Number(page.imageType)
    const number = (counts.get(type) ?? 0) + 1
    counts.set(type, number)
    return { id: page.id, index, label: `${type === 2 ? '答题卡' : '试卷'} · 第 ${number} 页` }
  })
})
const error = ref('')

// 一次只载入一页，并释放 Blob URL；切页或关闭时丢弃过期响应。
function clearImage() {
  if (imageUrl.value) URL.revokeObjectURL(imageUrl.value)
  imageUrl.value = ''
}

watch(practiceId, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  clearImage()
  pagesOwner.value = null
  pages.value = []
  pageIndex.value = 0
  error.value = ''
  listLoading.value = !!id
  imageLoading.value = false
  if (!id) return
  try {
    const response = await originalPracticeImages(id, controller.signal)
    if (!controller.signal.aborted && practiceId.value === id) {
      pagesOwner.value = id
      pages.value = response.data
    }
  } catch {
    if (!controller.signal.aborted && practiceId.value === id) error.value = '原图列表加载失败，请关闭后重试。'
  } finally {
    if (!controller.signal.aborted && practiceId.value === id) listLoading.value = false
  }
}, { immediate: true })

watch(() => [practiceId.value, pagesOwner.value, pages.value[pageIndex.value]] as const, async ([id, owner, page], _, onCleanup) => {
  if (!id || id !== owner || !page) { imageLoading.value = false; return }
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const isCurrentPage = () => !controller.signal.aborted && practiceId.value === id
    && pagesOwner.value === id && pages.value[pageIndex.value]?.id === page.id
  clearImage()
  error.value = ''
  imageLoading.value = true
  try {
    const blob = await originalPracticeImage(id, page.id, controller.signal)
    if (isCurrentPage()) imageUrl.value = URL.createObjectURL(blob)
  } catch {
    if (isCurrentPage()) error.value = '此页原图无法加载，可切换查看其他页。'
  } finally {
    if (isCurrentPage()) imageLoading.value = false
  }
})

onBeforeUnmount(clearImage)
</script>

<template>
  <el-dialog :model-value="practiceId !== null" title="上传原图"
    width="min(920px, 94vw)" append-to-body @update:model-value="practiceId = null">
    <el-select v-if="pages.length" v-model="pageIndex" aria-label="选择原图页" style="width: 240px">
      <el-option v-for="page in pageOptions" :key="page.id" :value="page.index" :label="page.label" />
    </el-select>
    <div v-loading="loading" class="original-image-preview">
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <el-image v-else-if="imageUrl" :src="imageUrl" alt="批改上传原图"
        :preview-src-list="[imageUrl]" preview-teleported />
      <el-empty v-else-if="!loading" description="这条记录没有可查看的上传图片" />
    </div>
  </el-dialog>
</template>

<style scoped>
.original-image-preview {
  min-height: 120px;
  margin-top: 12px;
  max-height: 65vh;
  overflow: auto;
  text-align: center;
}
.original-image-preview .el-image { max-width: 100%; }
</style>
