<!-- src/App.vue -->
<template>
  <router-view />
</template>

<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { useUserStore } from '@/stores/modules/user'

const userStore = useUserStore()

function reloadChangedSession(event: StorageEvent) {
  if (event.storageArea === localStorage && (event.key === 'token' || event.key === null)
      && (localStorage.getItem('token') || '') !== userStore.token) {
    window.location.reload()
  }
}

onMounted(async () => {
  window.addEventListener('storage', reloadChangedSession)
  // 如果有 token 但没有用户信息，则重新获取用户信息
  if (userStore.token && !userStore.userInfo) {
    try {
      await userStore.getUserInfo()
    } catch (error) {
      console.error('刷新后重新获取用户信息失败', error)
    }
  }
})
onUnmounted(() => window.removeEventListener('storage', reloadChangedSession))
</script>