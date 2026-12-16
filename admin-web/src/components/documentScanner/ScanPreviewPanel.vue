<script setup lang="ts">
defineProps<{ resultUrl: string; warnings: string[]; cameraReady: boolean; busy: boolean; canKeep: boolean }>()
const emit = defineEmits<{ adjust: []; rotate: []; retake: []; keep: [] }>()
</script>

<template>
  <img class="scan-result" :src="resultUrl" alt="裁边及透视校正后的扫描件" />
  <ul v-if="warnings.length" class="scan-warnings" role="alert">
    <li v-for="warning in warnings" :key="warning">{{ warning }}</li>
  </ul>
  <p v-else role="status">扫描件已通过本地检查。确认边缘、题干与答案都完整后加入列表。</p>
  <div class="scanner-actions">
    <el-button v-if="!cameraReady" :disabled="busy" @click="emit('adjust')">调整边框</el-button>
    <el-button :disabled="busy" @click="emit('rotate')">旋转 90°</el-button>
    <el-button @click="emit('retake')">重拍</el-button>
    <el-button type="primary" :disabled="!canKeep" @click="emit('keep')">收录本页</el-button>
  </div>
</template>

<style scoped>
.scanner p { margin: 0; }
.scan-result { display: block; width: auto; max-width: 100%; max-height: 50dvh; margin: auto; }
.scanner-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.scanner-actions :deep(.el-button) { margin: 0; min-height: 42px; }
.scan-warnings { padding-inline-start: 20px; color: var(--el-color-warning-dark-2); }
</style>
