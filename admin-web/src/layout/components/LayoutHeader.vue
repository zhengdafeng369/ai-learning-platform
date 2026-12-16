<script setup lang="ts">
import { useRouter } from 'vue-router'
import { ArrowDown, ArrowLeft, ArrowRight, Bell, Expand, Fold } from '@element-plus/icons-vue'
import type { Crumb } from '@/composables/useLayoutNavigation'

defineProps<{
  isCollapse: boolean
  canGoBack: boolean
  canGoForward: boolean
  breadcrumbs: Crumb[]
  unread: number
  avatar: string
  userName: string
}>()
const emit = defineEmits<{ toggle: []; notices: []; command: [command: string] }>()
const router = useRouter()
</script>

<template>
  <el-header class="layout-header">
    <div class="header-left">
      <button type="button" class="navigation-toggle" aria-label="切换导航"
              @click="emit('toggle')">
        <el-icon :size="20"><Fold v-if="!isCollapse" /><Expand v-else /></el-icon>
      </button>
      <div class="history-controls">
        <el-button :icon="ArrowLeft" text aria-label="后退" :disabled="!canGoBack" @click="router.back()" />
        <el-button :icon="ArrowRight" text aria-label="前进" :disabled="!canGoForward" @click="router.forward()" />
      </div>
      <nav aria-label="当前位置">
        <ol class="navigation-breadcrumb">
          <li v-for="(crumb, index) in breadcrumbs" :key="index">
            <span v-if="index" aria-hidden="true">/</span>
            <router-link :to="crumb.to" :aria-current="index === breadcrumbs.length - 1 ? 'page' : undefined">{{ crumb.label }}</router-link>
          </li>
        </ol>
      </nav>
    </div>
    <div class="header-right">
      <el-badge :value="unread" :hidden="!unread" :max="99">
        <el-button :icon="Bell" circle aria-label="系统通知" @click="emit('notices')" />
      </el-badge>
      <el-dropdown @command="emit('command', $event)">
        <span class="user-name" :aria-label="userName">
          <img v-if="avatar" class="user-avatar" :src="avatar" alt="" />
          <span v-else class="user-avatar" aria-hidden="true">{{ userName.slice(0, 1) }}</span>
          <span class="user-label">{{ userName }}</span><el-icon><ArrowDown /></el-icon>
        </span>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="profile">个人资料</el-dropdown-item>
            <el-dropdown-item command="access">使用权限</el-dropdown-item>
            <el-dropdown-item command="changePassword">修改密码</el-dropdown-item>
            <el-dropdown-item command="loginPhone">验证或更换登录手机号</el-dropdown-item>
            <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>
  </el-header>
</template>

<style scoped>
.layout-header {
  --el-header-height: 64px;
  background: #fff; border-bottom: 1px solid #e3eae5; display: flex;
  justify-content: space-between; align-items: center; padding: 0 24px; gap: 10px;
}
.header-left, .header-right, .user-name { display: flex; align-items: center; gap: 12px; }
.header-right { flex-shrink: 0; }
.user-name { cursor: pointer; gap: 8px; font-weight: 600; }
.user-avatar {
  object-fit: cover;
  display: grid; place-items: center; width: 32px; height: 32px; border-radius: 10px;
  background: #e3f1e8; color: #225744;
}
.navigation-toggle {
  display: grid;
  place-items: center;
  padding: 4px;
  border: 0;
  background: transparent;
  color: var(--el-text-color-primary);
  cursor: pointer;
}
@media (max-width: 720px) {
  .user-label { display: none; }
  .layout-main .layout-header { padding-inline: 12px; }
  .layout-main .layout-header .header-left,
  .layout-main .layout-header .header-right { gap: 8px; }
}
.history-controls { display: flex; flex-shrink: 0; }
.history-controls .el-button { padding-inline: 7px; margin-left: 0; }
.layout-header .header-left { min-width: 0; }
.navigation-breadcrumb { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; line-height: 1.35; margin: 0; padding: 0; list-style: none; }
.navigation-breadcrumb li { display: flex; align-items: center; gap: 8px; }
.navigation-breadcrumb li span { color: var(--el-text-color-secondary); }
.navigation-breadcrumb a { color: var(--el-text-color-primary); text-decoration: none; }
.navigation-breadcrumb a[aria-current="page"] { font-weight: 700; }
.navigation-breadcrumb a:hover, .navigation-breadcrumb a:focus-visible { color: var(--el-color-primary); text-decoration: underline; }
@media (max-width: 720px) {
  .layout-header { --el-header-height: 72px; }
  .history-controls .el-button { padding-inline: 3px; }
  .navigation-breadcrumb { font-size: 12px; gap: 3px 5px; }
}
</style>
