<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getAiRuntime, getLatestAiProbes, getSmsMode, getSubjectSwitches, setSmsEnabled, setSubjectSwitch,
  testOcr, type AiRuntimeSettings, type OcrProbe, type SmsMode,
} from '@/api/aiRuntime'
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

const settings = ref<AiRuntimeSettings>()
const probe = ref<OcrProbe>()
const loadingSettings = ref(false)
const failed = ref(false)
const pendingTest = ref(false)
const routeOperation = 'route_volcengine'

function time(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'short',
  }).format(new Date(value))
}

async function loadOcr() {
  loadingSettings.value = true
  failed.value = false
  try {
    const [settingsResponse, probesResponse] = await Promise.all([getAiRuntime(), getLatestAiProbes()])
    settings.value = settingsResponse.data
    probe.value = probesResponse.data.find(item => item.operation === routeOperation)
  } catch {
    failed.value = true
  } finally {
    loadingSettings.value = false
  }
}

async function runTest() {
  if (pendingTest.value) return
  try {
    await ElMessageBox.confirm(
      '将用合成卷测试火山引擎切题接口，会产生一次真实调用和费用。',
      '确认 OCR 测试',
    )
  } catch {
    return
  }
  pendingTest.value = true
  try {
    probe.value = (await testOcr(routeOperation)).data
    ElMessage.success('火山引擎切题接口测试完成')
  } catch { /* 请求层显示错误 */ }
  finally { pendingTest.value = false }
}

async function reloadAll() {
  void loadSms()
  void loadSubjectSwitches()
  await loadOcr()
}

onMounted(reloadAll)
</script>

<template>
  <el-card v-loading="loadingSettings" shadow="never">
    <template #header>
      <div class="runtime-heading">
        <h2>学科运行设置</h2>
        <el-button :disabled="loadingSettings || pendingTest" @click="reloadAll">重新加载</el-button>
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

    <el-divider content-position="left">OCR 识别链路</el-divider>
    <el-alert v-if="failed" type="error" title="无法加载 OCR 运行状态" :closable="false" />
    <template v-else>
      <p class="runtime-note">OCR 识别仅保留火山引擎：原卷使用试卷切题 API，独立答题卡使用 Seed 视觉识别，题目补全与批改使用 DeepSeek。不再提供其他 OCR 供应商选择。</p>
      <p v-if="settings">当前 OCR 链路：<strong>火山引擎（{{ settings.paperProvider }}）</strong></p>
      <div class="ocr-test-status" aria-live="polite">
        <el-button :loading="pendingTest" :disabled="loadingSettings || pendingTest" @click="runTest">
          测试切题接口
        </el-button>
        <span v-if="probe">
          <el-tag :type="probe.available ? 'success' : 'danger'" size="small">
            {{ probe.available ? '可用' : '异常' }}
          </el-tag>
          {{ probe.message }} · {{ time(probe.checkedAt) }}
          <span v-if="probe.elapsedMs != null"> · {{ probe.elapsedMs }} ms</span>
        </span>
      </div>
      <p class="runtime-note">测试会使用合成卷向火山引擎切题接口发起一次真实调用，可能产生费用；不会执行 Seed 识别或答题卡探测。</p>
    </template>
  </el-card>
</template>

<style scoped>
.runtime-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.runtime-heading h2 { margin: 0; font-size: 18px; }
.runtime-note { color: var(--el-text-color-secondary); margin: 10px 0 18px; }
.ocr-test-status { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin: 12px 0; }
.subject-switch { display: inline-flex; align-items: center; gap: 8px; white-space: nowrap; padding-inline-end: 12px; }
</style>
