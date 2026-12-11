<script setup lang="ts">
defineProps<{ checking: boolean; issues: string[]; errors: string[]; tooLarge: boolean }>()
</script>

<template>
  <p v-if="checking" role="status">正在本地检查图片…</p>
  <el-alert v-if="tooLarge" title="图片总大小接近或超过 100 MB，请减少页数或缩小图片后重选" type="error" :closable="false" />
  <el-alert v-for="(message, index) in errors" :key="'error-' + index" :title="message" type="error" :closable="false" />
  <el-alert v-for="(message, index) in issues" :key="'warning-' + index" :title="message" type="warning" :closable="false" />
</template>

<style>
.upload-image-quality-confirm .el-message-box__message {
  white-space: pre-line;
  overflow-wrap: anywhere;
  max-height: 45vh;
  overflow: auto;
}
</style>
