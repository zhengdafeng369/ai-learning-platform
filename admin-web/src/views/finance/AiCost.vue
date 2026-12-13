<script setup lang="ts">
import AiProviderStatus from './AiProviderStatus.vue'
import AppPagination from '@/components/AppPagination.vue'
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

type Kind = 'GRADING' | 'SIMILAR' | 'ASSEMBLY' | 'RECOGNITION'
type Task = { id: string; reference_id: string | null; title: string; status: string; created_at: string
  call_count: number; input_tokens: number; output_tokens: number; estimated_cost: number | null; unpriced_calls: number; same_paper?: boolean | null; reused_questions?: number | null;
  local_questions?: number | null; ai_questions?: number | null; generation_source?: string | null }
type Call = { stage?: string; model: string; input_tokens: number | null; output_tokens: number | null; created_at: string; ocr_units?: number; estimated_cost: number | null }
type Rate = { model: string; input_per_million: number | null; output_per_million: number | null; per_call: number | null }

const categories = { GRADING: '整卷批改', SIMILAR: '同类题生成', ASSEMBLY: '试卷生成', RECOGNITION: '教师拍照识题' }
const generationSources: Record<string, string> = { BANK: '已校验题库', TEMPLATE: '本地模板', AI: 'AI', MISSING: '待补' }
const statuses: Record<string, string> = { PENDING: '待处理', RUNNING: '处理中', COMPLETED: '已完成', PARTIAL: '部分完成', FAILED: '失败' }
const kind = ref<Kind>('GRADING')
const page = ref(1)
const tasks = ref<Task[]>([])
const loading = ref(false)
const failed = ref(false)
const more = computed(() => tasks.value.length > 50)
let loadSequence = 0
const current = ref<Task>()
const calls = ref<Call[]>([])
const assemblySlots = ref<{ slot_id: number; source: string }[]>([])
const assemblyDetail = ref(false)
const assemblySlotsFailed = ref(false)
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailFailed = ref(false)
let detailSequence = 0
const rates = ref<Rate[]>([])
const ratesOpen = ref(false)
const ratesLoading = ref(false)
const ratesFailed = ref(false)
const saving = ref(false)

async function load() {
  const sequence = ++loadSequence
  loading.value = true
  failed.value = false
  try {
    const result: { data: Task[] } = await request.get('/api/saas/ai-cost', { params: { kind: kind.value, offset: (page.value - 1) * 50 } })
    if (sequence === loadSequence) tasks.value = result.data
  } catch {
    if (sequence === loadSequence) { tasks.value = []; failed.value = true }
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}
function switchKind() {
  page.value = 1
  void load()
}
function turn(delta: number) {
  page.value += delta
  void load()
}
async function detail(row: Task) {
  const sequence = ++detailSequence
  current.value = row
  calls.value = []
  assemblySlots.value = []
  assemblyDetail.value = kind.value === 'ASSEMBLY'
  assemblySlotsFailed.value = false
  if (assemblyDetail.value) {
    void request.get<unknown, { data: { slot_id: number; source: string }[] }>('/api/saas/ai-cost/assembly-slots', { params: { id: row.id } })
      .then(result => { if (sequence === detailSequence) assemblySlots.value = result.data })
      .catch(() => { if (sequence === detailSequence) assemblySlotsFailed.value = true })
  }
  detailOpen.value = true
  detailLoading.value = true
  detailFailed.value = false
  try {
    const result: { data: Call[] } = await request.get('/api/saas/ai-cost/calls', { params: { kind: kind.value, id: row.id } })
    if (sequence === detailSequence) calls.value = result.data
  } catch {
    if (sequence === detailSequence) detailFailed.value = true
  } finally {
    if (sequence === detailSequence) detailLoading.value = false
  }
}
async function configure() {
  ratesOpen.value = true
  ratesLoading.value = true
  ratesFailed.value = false
  try {
    const result: { data: Rate[] } = await request.get('/api/saas/ai-cost/rates')
    rates.value = result.data
  } catch {
    ratesFailed.value = true
  } finally {
    ratesLoading.value = false
  }
}
async function save(rate: Rate) {
  saving.value = true
  try {
    await request.put('/api/saas/ai-cost/rates', { model: rate.model, inputPerMillion: rate.input_per_million,
      outputPerMillion: rate.output_per_million, perCall: rate.per_call })
    ElMessage.success('计价已保存')
    await load()
  } catch { /* 请求层已提示 */ }
  finally { saving.value = false }
}
function currency(amount: number) {
  return '¥' + Number(amount).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 10 })
}
onMounted(load)
</script>

<template>
  <el-card>
    <template #header><strong>AI 成本核算</strong></template>
    <AiProviderStatus />
    <p>金额按当前配置的供应商单价估算。更新单价会重新计算历史估算金额，实际支出以供应商账单为准。</p>
    <div class="toolbar">
      <el-select v-model="kind" aria-label="任务类型" @change="switchKind">
        <el-option v-for="(label, value) in categories" :key="value" :label="label" :value="value" />
      </el-select>
      <el-button :loading="loading" @click="load">刷新</el-button>
      <el-button @click="configure">供应商单价</el-button>
    </div>
    <el-alert v-if="failed" title="成本记录加载失败，可刷新重试" type="error" :closable="false" />
    <el-table v-loading="loading" :data="tasks.slice(0, 50)" empty-text="暂无任务记录">
      <el-table-column prop="title" label="任务" min-width="185" />
      <el-table-column prop="reference_id" label="试卷编号" min-width="170" />
      <el-table-column label="状态" width="100"><template #default="{ row }">{{ statuses[row.status] ?? row.status }}</template></el-table-column>
      <template v-if="kind === 'GRADING'">
        <el-table-column label="同卷" width="70"><template #default="{ row }">{{ row.same_paper == null ? '—' : row.same_paper ? '命中' : '未命中' }}</template></el-table-column>
        <el-table-column label="复用题数" width="90"><template #default="{ row }">{{ row.reused_questions ?? '—' }}</template></el-table-column>
        <el-table-column label="本地判分" width="90"><template #default="{ row }">{{ row.local_questions ?? '—' }}</template></el-table-column>
        <el-table-column label="AI 处理题" width="100"><template #default="{ row }">{{ row.ai_questions ?? '—' }}</template></el-table-column>
      </template>
      <el-table-column v-if="kind === 'SIMILAR'" label="生成来源" width="108">
        <template #default="{ row }">{{ generationSources[row.generation_source] ?? '未记录' }}</template>
      </el-table-column>
      <el-table-column prop="call_count" label="已记录调用" width="110" />
      <el-table-column prop="input_tokens" label="输入 Token" width="115" />
      <el-table-column prop="output_tokens" label="输出 Token" width="115" />
      <el-table-column label="估算金额" min-width="145">
        <template #default="{ row }">
          <template v-if="row.estimated_cost != null">{{ currency(row.estimated_cost) }}<span v-if="Number(row.unpriced_calls) > 0">（已计价部分）</span></template>
          <span v-else-if="Number(row.call_count) > 0">待核算</span>
          <span v-else-if="kind === 'SIMILAR' && (row.generation_source === 'BANK' || row.generation_source === 'TEMPLATE')">¥0.00</span>
          <span v-else-if="kind === 'GRADING'">无用量记录</span>
          <span v-else-if="row.status === 'RUNNING'">记录中</span>
          <span v-else>无模型调用记录</span>
          <small v-if="Number(row.unpriced_calls) > 0" class="subtle">{{ row.unpriced_calls }} 次缺单价或用量</small>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" min-width="164"><template #default="{ row }">{{ row.created_at?.replace('T', ' ').slice(0, 19) }}</template></el-table-column>
      <el-table-column label="操作" min-width="110">
        <template #default="{ row }">
          <el-button link type="primary" @click="detail(row)">查看明细</el-button>
          <el-button v-if="kind === 'GRADING' && row.status === 'FAILED' && row.reference_id" link type="warning"
            @click="$router.push({ name: 'ExamRecord', query: { recordId: row.reference_id } })">查看失败记录</el-button>
        </template>
      </el-table-column>
    </el-table>
    <AppPagination>
      <div class="app-pagination-controls">
        <el-button :disabled="page === 1 || loading" @click="turn(-1)">上一页</el-button>
        <span class="app-pagination-summary">第 {{ page }} 页</span>
        <el-button :disabled="!more || loading" @click="turn(1)">下一页</el-button>
      </div>
    </AppPagination>
  </el-card>

  <el-dialog v-model="detailOpen" title="成本明细" width="min(94vw, 920px)">
    <p v-if="current">{{ current.title }} · {{ current.id }}</p>
    <template v-if="assemblyDetail">
      <h3>各题位来源</h3>
      <el-alert v-if="assemblySlotsFailed" title="题位来源加载失败" type="error" :closable="false" />
      <el-table :data="assemblySlots" max-height="280" empty-text="暂无题位来源记录">
        <el-table-column prop="slot_id" label="题位" width="100" />
        <el-table-column label="生成来源"><template #default="{ row }">{{ generationSources[row.source] ?? '未记录' }}</template></el-table-column>
      </el-table>
      <h3>模型调用</h3>
    </template>
    <p v-if="(current?.call_count ?? 0) > 200">显示最近 200 条调用，任务汇总包含全部已记录调用。</p>
    <el-alert v-if="detailFailed" title="调用明细加载失败" type="error" :closable="false" />
    <el-table v-loading="detailLoading" :data="calls" empty-text="暂无调用记录">
      <el-table-column prop="model" label="模型或 OCR 接口" min-width="205" />
      <el-table-column label="环节" min-width="120"><template #default="{ row }">{{ row.stage ?? '模型请求' }}</template></el-table-column>
      <el-table-column label="输入 Token" width="115"><template #default="{ row }">{{ row.input_tokens ?? '—' }}</template></el-table-column>
      <el-table-column label="输出 Token" width="115"><template #default="{ row }">{{ row.output_tokens ?? '—' }}</template></el-table-column>
      <el-table-column label="用量" min-width="115"><template #default="{ row }">{{ row.ocr_units ? row.ocr_units + ' 次' : row.input_tokens == null || row.output_tokens == null ? '待核对' : '已记录' }}</template></el-table-column>
      <el-table-column label="估算金额" min-width="110"><template #default="{ row }">{{ row.estimated_cost == null ? '待核算' : currency(row.estimated_cost) }}</template></el-table-column>
    </el-table>
  </el-dialog>

  <el-dialog v-model="ratesOpen" title="供应商单价（人民币）" width="min(94vw, 960px)">
    <p>按供应商实际合同填写。模型按每百万 Token 计价，OCR 按次计价。</p>
    <el-alert v-if="ratesFailed" title="单价加载失败" type="error" :closable="false" />
    <el-table v-loading="ratesLoading" :data="rates" empty-text="产生第一笔调用后可录入该模型的单价">
      <el-table-column prop="model" label="模型或 OCR 接口" min-width="190" />
      <el-table-column label="输入 / 百万 Token" min-width="150"><template #default="{ row }"><el-input v-if="!row.model.startsWith('ocr:')" v-model="row.input_per_million" inputmode="decimal" aria-label="输入单价" /></template></el-table-column>
      <el-table-column label="输出 / 百万 Token" min-width="150"><template #default="{ row }"><el-input v-if="!row.model.startsWith('ocr:')" v-model="row.output_per_million" inputmode="decimal" aria-label="输出单价" /></template></el-table-column>
      <el-table-column label="OCR 每次" min-width="125"><template #default="{ row }"><el-input v-if="row.model.startsWith('ocr:')" v-model="row.per_call" inputmode="decimal" aria-label="OCR 单价" /></template></el-table-column>
      <el-table-column label="操作" width="80"><template #default="{ row }"><el-button link type="primary" :disabled="saving" @click="save(row)">保存</el-button></template></el-table-column>
    </el-table>
  </el-dialog>
</template>

<style scoped>
.toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-block: 16px; }
.toolbar .el-select { width: 180px; }
.toolbar .el-button { margin-left: 0; }
.subtle { display: block; color: var(--el-text-color-secondary); }
</style>
