<script setup lang="ts">
defineProps<{ title: string; description: string }>()
</script>

<template>
  <header class="workspace-page-header">
    <div>
      <h1>{{ title }}</h1>
      <p>{{ description }}</p>
    </div>
    <div v-if="$slots.default" class="page-actions"><slot /></div>
  </header>
</template>

<style scoped>
.workspace-page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
  padding: clamp(22px, 4vw, 40px);
  border: 1px solid #d7e6d9;
  border-radius: 18px;
  background: radial-gradient(ellipse at right top, #d5e8d6, transparent 65%), #eaf3e9;
}
h1 { margin: 0 0 10px; color: #183d30; font-size: clamp(28px, 4vw, 38px); line-height: 1.2; }
p { margin: 0; color: var(--el-text-color-secondary); line-height: 1.6; }
.page-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
</style>
