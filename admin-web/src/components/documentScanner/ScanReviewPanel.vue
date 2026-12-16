<script setup lang="ts">
defineProps<{
  pages: { file: File; url: string }[]
  busy: boolean
  pageLimit: number
  capacity: number
}>()
const emit = defineEmits<{ rotate: [index: number]; remove: [index: number]; resume: []; finish: [] }>()
</script>

<template>
  <p role="status">已收录 {{ pages.length }} 页。请确认题干和作答完整，页面顺序与试卷一致。</p>
  <ol class="scanned-pages">
    <li v-for="(page, index) in pages" :key="page.url">
      <el-image :src="page.url" :alt="`扫描件第 ${index + 1} 页`" :preview-src-list="pages.map(item => item.url)"
        :initial-index="index" preview-teleported />
      <span>第 {{ index + 1 }} 页</span>
      <el-button link :disabled="busy" :aria-label="`旋转第 ${index + 1} 页`" @click="emit('rotate', index)">旋转</el-button>
      <el-button link type="danger" :disabled="busy" :aria-label="`删除第 ${index + 1} 页`" @click="emit('remove', index)">删除</el-button>
    </li>
  </ol>
  <div class="scanner-actions">
    <el-button :disabled="busy || pages.length >= pageLimit" @click="emit('resume')">继续扫描</el-button>
    <el-button type="primary" :disabled="busy || !pages.length || capacity <= 0" @click="emit('finish')">完成，加入上传列表</el-button>
  </div>
</template>

<style scoped>
.scanner p { margin: 0; }
.scanner-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.scanner-actions :deep(.el-button) { margin: 0; min-height: 42px; }
.scanned-pages { display: grid; grid-template-columns: repeat(auto-fill, minmax(105px, 1fr)); padding: 0; gap: 12px; list-style: none; }
.scanned-pages li { display: grid; gap: 6px; text-align: center; }
.scanned-pages :deep(.el-image) { height: 116px; cursor: zoom-in; }
.scanned-pages :deep(.el-image__inner) { object-fit: contain; }
</style>
