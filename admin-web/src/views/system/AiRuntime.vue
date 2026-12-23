<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getSmsMode, getSubjectSwitches, setSmsEnabled, setSubjectSwitch, type SmsMode } from '@/api/aiRuntime'
import { practiceSchoolStages, practiceSubjectsForStage } from '@/api/practiceSubjects'

const smsMode = ref<SmsMode>()
const smsBusy = ref(false)
const smsLabels = { LIVE: '真实发送', DISABLED: '已暂停', SIMULATED: '本地模拟' }

async function loadSms() {
  smsBusy.value = true
  try {
    smsMode.value = (await getSmsMode()).data
  } catch {
    smsMode.value = undefined
  } finally {
    smsBusy.value = false
  }
}

async function changeSms(enabled: boolean) {
  smsBusy.value = true
  try {
    smsMode.value = (await setSmsEnabled(enabled)).data
    ElMessage.success('短信验证码设置已生效')
  } catch { /* 保留上次读取的状态 */ }
  finally { smsBusy.value = false }
}

onMounted(loadSms)

const openSubjects = ref<string[]>([])
const switchesReady = ref(false)
const switchingSubject = ref('')
async function loadSubjectSwitches() {
  switchesReady.value = false
  try {
    openSubjects.value = (await getSubjectSwitches()).data
    switchesReady.value = true
  } catch { /* 请求层显示错误 */ }
}
async function changeSubject(code: string, enabled: boolean) {
  switchingSubject.value = code
  try {
    await setSubjectSwitch(code, enabled)
    openSubjects.value = enabled ? [...openSubjects.value, code] : openSubjects.value.filter(item => item !== code)
  } catch { /* 保留原开关状态 */ }
  finally { switchingSubject.value = '' }
}
onMounted(loadSubjectSwitches)
import { getAiRuntime, getLatestAiProbes, getOcrPrices, testOcr, updateAiRuntime } from '@/api/aiRuntime'
import type { AiRuntimeSettings, OcrPrice, OcrProbe } from '@/api/aiRuntime'

const settings = ref<AiRuntimeSettings>()
const saved = ref<AiRuntimeSettings>()
const loading = ref(false)
const saving = ref(false)
const failed = ref(false)
const changed = computed(() => JSON.stringify(settings.value) !== JSON.stringify(saved.value))

const routes = [
  { id: 'baidu', label: '百度 OCR' },
  { id: 'aliyun', label: '阿里云 OCR' },
  { id: 'volcengine', label: '火山引擎 Seed 2.1' },
] as const
const switching = computed(() => settings.value?.paperProvider !== saved.value?.paperProvider)
const routeOperation = computed(() => settings.value ? `route_${settings.value.paperProvider}` : '')
const selectedTest = computed(() => tests.value[routeOperation.value])
const clock = ref(Date.now())
const requiredTestPassed = computed(() => {
  const probe = selectedTest.value
  const age = clock.value - Date.parse(probe?.checkedAt ?? "")
  return !!probe?.available && age >= 0 && age < 600_000
})

function accept(value: AiRuntimeSettings) {
  saved.value = value
  settings.value = { ...value }
}

async function load() {
  loading.value = true
  failed.value = false
  try {
    accept((await getAiRuntime()).data)
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!settings.value || !changed.value || saving.value || (switching.value && !requiredTestPassed.value)) return
  saving.value = true
  try {
    accept((await updateAiRuntime(settings.value)).data)
    ElMessage.success('已保存，对新开始的任务立即生效')
  } catch {
    // The request interceptor shows the server error. Keep this draft editable.
  } finally {
    saving.value = false
  }
}

const providers = [
  { name: '阿里云', operations: [
    { code: 'RecognizeEduPaperStructed', label: '精细版结构化切题' },
    { code: 'RecognizeEduPaperCut', label: '普通试卷切题' },
    { code: 'RecognizeAdvanced', label: '全文识别高精版' },
  ] },
  { name: '百炼', operations: [{ code: 'dashscope_vision', label: '视觉模型接口' }] },
  { name: '百度智能云', operations: [
    { code: 'paper_cut_edu', label: '试卷切题' },
    { code: 'doc_analysis', label: '试卷分析与识别' },
    { code: 'accurate', label: '通用高精度含位置版（补漏题号）' },
    { code: 'handwriting', label: '手写文字识别（疑难作答核对）' },
  ] },
  { name: '火山引擎', operations: [{ code: 'route_volcengine', label: '切题接口（仅切题）' }] },
]
const prices = ref<Record<string, OcrPrice>>({})
const loadingPrices = ref(false)
const pricesFailed = ref(false)
const tests = ref<Record<string, OcrProbe>>({})
const pendingTest = ref('')
function time(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'short',
  }).format(new Date(value))
}

async function reloadPrices() {
  if (loadingPrices.value) return
  loadingPrices.value = true
  pricesFailed.value = false
  try {
    const response = await getOcrPrices()
    prices.value = Object.fromEntries(response.data.map(entry => [entry.operation, entry]))
  } catch {
    pricesFailed.value = true
  } finally {
    loadingPrices.value = false
  }
}

async function runTest(operation: string) {
  if (pendingTest.value) return
  pendingTest.value = operation
  try {
    await ElMessageBox.confirm(
      operation === 'route_volcengine'
        ? '将用合成卷测试火山引擎切题接口，会产生一次真实调用和费用。'
        : operation.startsWith('route_')
          ? '将用合成卷测试整页、区域转写及答题卡，可能产生多次真实调用和费用。'
          : '将用合成图发起一次真实接口调用，可能消耗额度或产生费用。',
      '确认 OCR 测试',
    )
  } catch {
    pendingTest.value = ''
    return
  }
  try {
    tests.value[operation] = (await testOcr(operation)).data
    clock.value = Date.now()
  } catch {
    delete tests.value[operation]
  } finally {
    pendingTest.value = ''
  }
}

let clockTimer: ReturnType<typeof setInterval> | undefined
onMounted(() => {
  clockTimer = setInterval(() => { clock.value = Date.now() }, 1000)
  void getLatestAiProbes().then(({ data }) => {
    for (const probe of data) {
      if (!tests.value[probe.operation]) tests.value[probe.operation] = probe
    }
  }).catch(() => {})
  void load()
  void reloadPrices()
})
onUnmounted(() => clearInterval(clockTimer))
</script>

<template>
  <el-card v-loading="loading" shadow="never">
    <template #header>
      <div class="runtime-heading">
        <h2>学科运行设置</h2>
        <el-button :disabled="loading || saving" @click="load(); loadSubjectSwitches(); loadSms()">重新加载</el-button>
      </div>
    </template>

    <el-divider content-position="left">短信验证码</el-divider>
    <el-space wrap>
      <el-switch aria-label="发送手机短信验证码" :model-value="smsMode === 'LIVE'"
        :disabled="smsBusy || !smsMode" :loading="smsBusy" @change="changeSms(smsMode !== 'LIVE')" />
      <span>{{ smsMode ? smsLabels[smsMode] : '未读取到短信设置' }}</span>
      <span>关闭后，个人及机构注册无需短信验证码，手机号仍待验证。绑定手机和短信找回密码暂停。</span>
    </el-space>

    <el-divider content-position="left">学段与科目开放</el-divider>
    <el-alert v-if="!switchesReady" type="warning" title="正在读取科目开放状态，读取成功后可修改" :closable="false" />
    <el-form label-width="72px">
      <el-form-item v-for="(stageLabel, stage) in practiceSchoolStages" :key="stage" :label="stageLabel">
        <el-space wrap>
          <div v-for="[code, label] in practiceSubjectsForStage(stage)" :key="code" class="subject-switch">
            <span>{{ label }}</span>
            <el-switch :aria-label="stageLabel + label" :model-value="openSubjects.includes(code)"
              :disabled="!switchesReady || !!switchingSubject" :loading="switchingSubject === code"
              @change="changeSubject(code, !openSubjects.includes(code))" />
          </div>
        </el-space>
      </el-form-item>
    </el-form>
    <el-alert v-if="failed" type="error" title="无法加载 AI 运行设置" :closable="false" />
    <el-form v-else-if="settings" label-position="top" :disabled="saving">
      <p class="runtime-note">设置对全平台生效。新开始的任务采用最新配置，运行中的任务继续使用原配置。</p>
      <el-form-item label="OCR 链路">
        <el-radio-group v-model="settings.paperProvider" :disabled="!!pendingTest">
          <el-radio-button v-for="route in routes" :key="route.id" :value="route.id">
            {{ route.label }}
          </el-radio-button>
        </el-radio-group>
      </el-form-item>
      <p class="runtime-note">当前生效：{{ routes.find(route => route.id === saved?.paperProvider)?.label }}。可先使用合成卷测试目标链路（火山引擎仅验证切题接口）。疑难题在批改结果中使用千问网页版复核。</p>
      <div class="ocr-test-status" aria-live="polite">
        <el-button :loading="pendingTest === routeOperation" :disabled="!!pendingTest" @click="runTest(routeOperation)">
          {{ routeOperation === 'route_volcengine' ? '切换前验证切题接口' : '切换前验证整条链路' }}
        </el-button>
        <span v-if="selectedTest">
          <el-tag :type="selectedTest.available ? 'success' : 'danger'" size="small">
            {{ selectedTest.available ? '通过' : '失败' }}
          </el-tag>
          {{ selectedTest.message }} · {{ time(selectedTest.checkedAt) }}
        </span>
      </div>
      <el-button type="primary" :disabled="!changed || !!pendingTest || (switching && !requiredTestPassed)" :loading="saving" @click="save">
        {{ switching ? '切换 OCR 链路' : '保存设置' }}
      </el-button>
    </el-form>
  </el-card>

  <el-card class="diagnostics" shadow="never">
    <template #header>
      <div class="runtime-heading">
        <h2>OCR 单接口排查与公开单价</h2>
        <el-button :loading="loadingPrices" @click="reloadPrices">刷新官方单价</el-button>
      </div>
    </template>
    <p class="runtime-note">单接口探测用于定位故障，可能消耗额度。切换时以目标链路验证结果为准（火山引擎仅验证切题接口）。公开单价为人民币按量后付费，实际扣费以账号账单为准。</p>
    <el-alert v-if="pricesFailed" type="warning" title="暂时无法刷新官网报价" :closable="false" />
    <section v-for="provider in providers" :key="provider.name" class="ocr-provider">
      <h3>{{ provider.name }}</h3>
      <div v-for="operation in provider.operations" :key="operation.code" class="ocr-operation">
        <div>
          <strong>{{ operation.label }}</strong>
          <div><code>{{ operation.code }}</code></div>
          <div class="ocr-test-status" aria-live="polite">
            <template v-if="tests[operation.code]">
              <el-tag :type="tests[operation.code]?.available ? 'success' : 'danger'" size="small">
                {{ tests[operation.code]?.available ? '可用' : '失败' }}
              </el-tag>
              {{ tests[operation.code]?.message }}
              · {{ time(tests[operation.code]?.checkedAt || '') }}
              <span v-if="tests[operation.code]?.elapsedMs != null"> · {{ tests[operation.code]?.elapsedMs }} ms</span>
            </template>
          </div>
        </div>
        <div>
          <template v-if="prices[operation.code]?.tiers.length">
            <div v-for="tier in prices[operation.code]?.tiers" :key="tier.range">
              {{ tier.range }} · <strong>¥{{ tier.price }}/次</strong>
            </div>
          </template>
          <span v-else>{{ loadingPrices ? '正在获取官网报价…' : '暂无可核实的官网报价' }}</span>
          <div v-if="prices[operation.code]">
            <a :href="prices[operation.code]?.source" target="_blank" rel="noopener noreferrer">官网来源</a>
            <span v-if="prices[operation.code]?.fetchedAt">
              · {{ prices[operation.code]?.stale ? '上次取得' : '获取于' }}
              {{ time(prices[operation.code]?.fetchedAt || '') }}
            </span>
          </div>
        </div>
        <el-button :disabled="Boolean(pendingTest) && pendingTest !== operation.code"
          :loading="pendingTest === operation.code" @click="runTest(operation.code)">测试接口</el-button>
      </div>
    </section>
  </el-card>
</template>

<style scoped>
.runtime-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.runtime-heading h2 { margin: 0; font-size: 18px; }
.runtime-note { color: var(--el-text-color-secondary); margin: 0 0 18px; }
.diagnostics { margin-top: 20px; }
.ocr-provider h3 { font-size: 16px; margin-bottom: 8px; }
.ocr-operation { display: grid; grid-template-columns: minmax(170px, 1fr) minmax(200px, 1fr) auto;
  align-items: start; gap: 16px; padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); }
.ocr-test-status { margin-top: 6px; }
@media (max-width: 680px) { .ocr-operation { grid-template-columns: 1fr; } }
.el-select { max-width: 420px; width: 100%; }
.subject-switch { display: inline-flex; align-items: center; gap: 8px; white-space: nowrap; padding-inline-end: 12px; }
</style>
