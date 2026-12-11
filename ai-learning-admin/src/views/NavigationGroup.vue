<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'

const route = useRoute()
const permissions = usePermissionStore()
const group = computed(() => permissions.menuList.find(item => item.path === route.path && item.children?.length))
</script>

<template>
  <el-card v-if="group">
    <template #header><strong>{{ group.meta.title }}</strong></template>
    <nav class="group-links" :aria-label="group.meta.title">
      <router-link v-for="item in group.children" :key="item.path" :to="item.path">{{ item.meta.title }}</router-link>
    </nav>
  </el-card>
</template>

<style scoped>
.group-links { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 180px), 1fr)); gap: 12px; }
.group-links a { display: block; padding: 14px; border: 1px solid var(--el-border-color); border-radius: 6px; color: var(--el-color-primary); }
.group-links a:hover, .group-links a:focus-visible { background: var(--el-color-primary-light-9); }
</style>
