<script setup lang="ts">
const time = defineModel<string>({ required: true })
defineProps<{ disabled?: boolean }>()
</script>

<template>
  <div class="exam-time">
    <el-date-picker v-model="time" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"
      format="YYYY-MM-DD HH:mm" aria-label="考试时间" placeholder="选择实际考试时间"
      :disabled="disabled" :value-on-clear="''" />
    <small>请填写实际考试时间（北京时间）。系统会按这个时间将本卷计入周、月或季度，并分析知识点掌握变化。</small>
  </div>
</template>

<style scoped>
.exam-time { display: grid; gap: 4px; min-width: 0; }
.exam-time small { color: var(--el-text-color-secondary); line-height: 1.5; }
.exam-time :deep(.el-date-editor) { max-width: 100%; }
</style>
