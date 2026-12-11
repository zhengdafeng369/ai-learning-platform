<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const states = [
  { value: 'unknown', label: '待确认' },
  { value: 'not_registered', label: '未注册' },
  { value: 'registered', label: '已注册' }
] as const
type Status = typeof states[number]['value']
type Source = {
  id: string
  name: string
  registrationUrl: string
  integration: string
  status: Status
  updatedAt?: string | null
}

const sites = ref<Source[]>([])
const loading = ref(false)
const loadFailed = ref(false)
const saving = ref('')

async function load() {
  loadFailed.value = false
  loading.value = true
  try {
    const response: { data: Source[] } = await request.get('/api/dashboard/paper-source-accounts')
    sites.value = response.data
  } catch {
    loadFailed.value = true
  } finally {
    loading.value = false
  }
}

async function save(site: Source, status: Status) {
  if (saving.value || site.status === status) return
  saving.value = site.id
  try {
    const response: { data: Source[] } = await request.put('/api/dashboard/paper-source-accounts/' + site.id, { status })
    sites.value = response.data
    ElMessage.success('注册状态已保存')
  } catch {
    // The request interceptor reports the failure. Keep the saved status on screen.
  } finally {
    saving.value = ''
  }
}
onMounted(load)
</script>

<template>
  <el-card class="paper-sources" shadow="never" v-loading="loading">
    <template #header><strong>试卷来源网站</strong></template>
    <p>在网站完成注册后，可在这里更新账号状态。后台使用情况见「代码接入」。</p>
    <el-alert v-if="loadFailed" type="error" title="无法读取注册状态" :closable="false">
      <el-button link type="primary" @click="load">重试</el-button>
    </el-alert>
    <el-table v-else :data="sites" row-key="id">
      <el-table-column prop="name" label="网站" min-width="100" />
      <el-table-column label="注册状态" min-width="145">
        <template #default="{ row }">
          <el-select :model-value="row.status" :aria-label="row.name + '注册状态'"
            :disabled="Boolean(saving)" :loading="saving === row.id" @change="save(row, $event)">
            <el-option v-for="state in states" :key="state.value" :label="state.label" :value="state.value" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column prop="integration" label="代码接入" min-width="235" />
      <el-table-column label="操作" min-width="105">
        <template #default="{ row }">
          <el-link :href="row.registrationUrl" target="_blank" rel="noopener noreferrer">注册入口</el-link>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>

<style scoped>
.paper-sources { margin-top: 20px; }
.paper-sources p { margin-top: 0; color: var(--el-text-color-secondary); }
</style>
