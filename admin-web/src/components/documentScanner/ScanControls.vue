<script setup lang="ts">
import { Camera, Picture, RefreshLeft } from '@element-plus/icons-vue'

defineProps<{
  busy: boolean
  cameraReady: boolean
  pages: { file: File; url: string }[]
  secureCameraPage: boolean
  error: string
}>()
const emit = defineEmits<{ gallery: []; shutter: []; batch: []; retry: [] }>()
</script>

<template>
  <div class="scan-controls">
    <button type="button" class="scan-text-button scan-import" :disabled="busy" @click="emit('gallery')">
      <el-icon><Picture /></el-icon><span>相册</span>
    </button>
    <button type="button" class="scan-shutter" :disabled="busy"
      :aria-label="cameraReady ? '拍摄' : '用系统相机拍照'"
      @click="emit('shutter')"><el-icon><Camera /></el-icon></button>
    <button v-if="pages.length" type="button" class="scan-text-button scan-done" :disabled="busy"
      :aria-label="`查看已扫 ${pages.length} 页`" @click="emit('batch')">
      <img :src="pages[pages.length - 1]?.url" alt="" /><span>完成 · {{ pages.length }} 页</span>
    </button>
    <button v-else-if="secureCameraPage && !cameraReady && error" type="button" class="scan-text-button"
      :disabled="busy" @click="emit('retry')"><el-icon><RefreshLeft /></el-icon><span>重试</span></button>
    <span v-else aria-hidden="true"></span>
  </div>
</template>

<style scoped>
.scan-text-button {
  min-height: 40px; padding: 6px 12px; border: 0; border-radius: 999px; background: transparent;
  color: inherit; cursor: pointer; font: inherit;
}
.scan-controls { display: grid; grid-template-columns: repeat(3, 1fr); align-items: center; justify-items: center; }
.scan-controls .scan-text-button { display: grid; justify-items: center; gap: 4px; padding: 4px; font-size: 13px; }
.scan-controls .scan-text-button .el-icon { font-size: 22px; }
.scan-shutter { width: 68px; height: 68px; border-radius: 50%; border: 2px solid #b5ebc8;
  background: #b5ebc8; box-shadow: inset 0 0 0 5px #17352a; color: #17352a; font-size: 28px; cursor: pointer; }
.scan-shutter:disabled, .scan-text-button:disabled { opacity: .55; }
.scan-done img { width: 34px; height: 42px; object-fit: contain; border: 1px solid #5b8770; border-radius: 4px; }
</style>
