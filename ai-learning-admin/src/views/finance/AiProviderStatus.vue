<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { getLatestAiProbes, testOcr, type OcrProbe } from '@/api/aiRuntime'

const providers = [
  { name: '阿里云', recharge: 'https://usercenter2.aliyun.com/', resources: 'https://ocr.console.aliyun.com/',
    services: [
      { operation: 'RecognizeEduPaperStructed', name: '试卷结构化识别' },
      { operation: 'RecognizeEduPaperCut', name: '试卷切题' },
      { operation: 'RecognizeAdvanced', name: '全文高精度识别' },
      { operation: 'dashscope_vision', name: '百炼视觉兜底' }
    ] },
  { name: '百度智能云', recharge: 'https://console.bce.baidu.com/finance/', resources: 'https://console.bce.baidu.com/ai/#/ai/ocr/overview/index',
    services: [
      { operation: 'paper_cut_edu', name: '试卷切题' },
      { operation: 'doc_analysis', name: '试卷分析与识别' },
      { operation: 'accurate', name: '高精度文字识别' },
      { operation: 'handwriting', name: '手写文字识别' }
    ] }
]
const probes = reactive<Record<string, OcrProbe>>({})
const pending = ref('')
const loading = ref(false)
const loadError = ref(false)
const dateFormat = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit',
  day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false })

function checkedAt(value?: string) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : dateFormat.format(date)
}

async function load() {
  loading.value = true
  loadError.value = false
  try {
    const { data } = await getLatestAiProbes()
    for (const probe of data) probes[probe.operation] = probe
  } catch { loadError.value = true }
  finally { loading.value = false }
}

async function verify(operation: string) {
  if (pending.value || loading.value) return
  pending.value = operation
  try {
    const { data } = await testOcr(operation)
    probes[operation] = data
  } catch {
    await load()
  } finally { pending.value = '' }
}
onMounted(load)
</script>

<template>
  <section class="status" v-loading="loading">
    <div class="status-heading">
      <h3>识别服务状态</h3>
      <el-space wrap>
        <el-button :disabled="!!pending" @click="load">刷新探测记录</el-button>
        <el-button @click="$router.push({ name: 'ExamRecord' })">查看批改记录</el-button>
      </el-space>
    </div>
    <p>状态以最近一次测试图探测为准。处理充值或资源包问题后，点「验证恢复」。失败试卷可在批改记录中使用原图重新批改。</p>
    <el-alert v-if="loadError" type="error" title="探测记录加载失败，请刷新重试" :closable="false" />
    <div v-for="provider in providers" :key="provider.name" class="provider">
      <div class="status-heading">
        <h4>{{ provider.name }}</h4>
        <el-space wrap>
          <el-link :href="provider.recharge" target="_blank" rel="noopener noreferrer" type="primary">前往充值</el-link>
          <el-link :href="provider.resources" target="_blank" rel="noopener noreferrer" type="primary">管理或续购 OCR 资源</el-link>
        </el-space>
      </div>
      <el-table :data="provider.services" size="small">
        <el-table-column prop="name" label="接口" min-width="130" />
        <el-table-column label="最近状态" width="104">
          <template #default="{ row }">
            <el-tag :type="!probes[row.operation] ? 'info' : probes[row.operation]?.available ? 'success' : 'danger'">
              {{ !probes[row.operation] ? '未探测' : probes[row.operation]?.available ? '可用' : '异常' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="探测时间（北京时间）" min-width="175">
          <template #default="{ row }">{{ checkedAt(probes[row.operation]?.checkedAt) }}</template>
        </el-table-column>
        <el-table-column label="探测结果或失败原因" min-width="220">
          <template #default="{ row }">
            {{ probes[row.operation]?.message || '—' }}
            <span v-if="probes[row.operation]?.elapsedMs != null"> · {{ probes[row.operation]?.elapsedMs }} ms</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="!!pending && pending !== row.operation" :loading="pending === row.operation"
              @click="verify(row.operation)">{{ probes[row.operation]?.available === false ? '验证恢复' : '测试图片' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </section>
</template>

<style scoped>
.status { margin-block: 12px 24px; }
.status-heading { display: flex; align-items: center; flex-wrap: wrap; justify-content: space-between; gap: 8px; }
.status-heading h3, .status-heading h4 { margin: 0; }
.status p { color: var(--el-text-color-secondary); }
.provider { border: 1px solid var(--el-border-color-light); padding: 12px; border-radius: 8px; margin-bottom: 12px; }
</style>
