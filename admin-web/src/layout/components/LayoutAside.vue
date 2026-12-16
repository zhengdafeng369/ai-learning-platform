<script setup lang="ts">
import { menuIcon } from '@/composables/useLayoutNavigation'
import type { MenuItem } from '@/types/menu'

defineProps<{ isCollapse: boolean; mobileOpen: boolean; activeMenu: string; menuList: MenuItem[] }>()
const emit = defineEmits<{ close: [] }>()
</script>

<template>
  <el-aside :width="isCollapse ? '64px' : '220px'" class="layout-aside" :class="{ 'mobile-open': mobileOpen }">
    <router-link to="/" class="brand" aria-label="五彩石首页" @click="emit('close')">
      <span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i><i></i></span>
      <span v-if="!isCollapse">五彩石</span>
    </router-link>
    <el-scrollbar>
      <el-menu :default-active="activeMenu" :collapse="isCollapse" :collapse-transition="false" router @select="emit('close')">
        <template v-for="menu in menuList" :key="menu.path">
          <el-menu-item v-if="!menu.children" :index="menu.path">
            <el-icon aria-hidden="true"><component :is="menuIcon(menu.meta.icon)" /></el-icon>
            <template #title>{{ menu.meta.title }}</template>
          </el-menu-item>
          <el-sub-menu v-else :index="menu.path">
            <template #title>
              <el-icon aria-hidden="true"><component :is="menuIcon(menu.meta.icon)" /></el-icon>
              <span>{{ menu.meta.title }}</span>
            </template>
            <el-menu-item v-for="child in menu.children" :key="child.path" :index="child.path">
              <el-icon aria-hidden="true"><component :is="menuIcon(child.meta.icon)" /></el-icon>
              <template #title>{{ child.meta.title }}</template>
            </el-menu-item>
          </el-sub-menu>
        </template>
      </el-menu>
    </el-scrollbar>
  </el-aside>
</template>

<style scoped>
.layout-aside {
  display: flex;
  flex-direction: column;
  background: #162d29;
  transition: width 0.2s ease;
}
.brand {
  display: flex; align-items: center; gap: 12px; min-height: 76px;
  padding-inline: 17px; color: #f6faf6; text-decoration: none; white-space: nowrap;
  font-size: 19px; font-weight: 700; letter-spacing: .08em;
}
.brand-mark {
  flex: 0 0 30px; height: 30px; display: grid; grid-template-columns: repeat(2, 1fr);
  gap: 3px; transform: rotate(-8deg);
}
.brand-mark i { background: #91d6ae; border-radius: 5px 5px 2px 5px; }
.brand-mark i:nth-child(2) { background: #ebbd80; border-radius: 5px 5px 5px 2px; }
.brand-mark i:nth-child(3) { background: #6ba698; border-radius: 5px 2px 5px 5px; }
.brand-mark i:nth-child(4) { background: #bdc9ed; border-radius: 2px 5px 5px 5px; }
.layout-aside :deep(.el-scrollbar) { flex: 1; min-height: 0; }
.layout-aside :deep(.el-menu) {
  --el-menu-bg-color: #162d29;
  --el-menu-text-color: #c4d6ce;
  --el-menu-hover-bg-color: #223e36;
  --el-menu-active-color: #e2f4e9;
  --el-menu-item-height: 43px;
  border: 0;
}
.layout-aside :deep(.el-menu-item), .layout-aside :deep(.el-sub-menu__title) {
  border-radius: 9px; margin: 4px 8px;
}
.layout-aside :deep(.el-menu-item.is-active) { background: #315548; font-weight: 650; }
.layout-aside :deep(.el-menu--collapse .el-menu-item),
.layout-aside :deep(.el-menu--collapse .el-sub-menu__title) { margin-inline: 0; }
@media (max-width: 720px) {
  .layout-aside {
    display: none;
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 1001;
    width: 220px !important;
    overflow: auto;
  }
  .layout-aside.mobile-open { display: flex; }
}
</style>
