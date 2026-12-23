<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Camera, RefreshRight, Upload } from '@element-plus/icons-vue'
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import PracticeSubjectSelect from '@/components/PracticeSubjectSelect.vue'
import type { PracticeSchoolStage } from '@/api/practiceSubjects'
import { buildScanMetadata } from './capture'
import { DocumentScanner, type CaptureOutcome } from './DocumentScanner'
import type { ScannerStage } from './types'
import { uploadScan } from './upload'

const props = withDefaults(defineProps<{
  /** 是否默认开启自动捕获（可在页面内切换）。 */
  autoCapture?: boolean
  /** 捕获后是否自动上传；默认 false 先预览确认。 */
  autoUpload?: boolean
  /** 上传接口地址，默认沿用现有练习上传接口。 */
  uploadUrl?: string
  /** 主文件字段名，默认 paperFiles。 */
  fileField?: string
  /** 外部传入的固定业务字段；传入后不再展示内置表单。 */
  uploadFields?: Record<string, string>
}>(), {
  autoCapture: true,
  autoUpload: false,
  uploadUrl: '/api/practice/upload',
  fileField: 'paperFiles',
})

const emit = defineEmits<{
  /** 捕获并处理完成，抛出结果与元数据。 */
  captured: [outcome: CaptureOutcome]
  /** 上传成功，抛出后端返回数据。 */
  uploaded: [data: unknown]
}>()

const videoRef = ref<HTMLVideoElement>()
const overlayRef = ref<HTMLCanvasElement>()
const fallbackInput = ref<HTMLInputElement>()

const ready = ref(false)
const loadError = ref('')
const stage = ref<ScannerStage>('idle')
const statusText = ref('正在加载扫描组件…')
const errorText = ref('')
const autoCapture = ref(props.autoCapture)
const cameraActive = ref(false)
const videoAspect = ref(0)
const frameStyle = computed(() => (videoAspect.value > 0 ? { aspectRatio: String(videoAspect.value) } : {}))

const previewUrl = ref('')
const captured = ref<CaptureOutcome | null>(null)
const uploading = ref(false)

// 独立使用时，确认上传前需要补齐现有练习上传接口要求的业务字段。
const title = ref(`扫描练习-${formatNow()}`)
const subject = ref('')
const schoolStage = ref<PracticeSchoolStage | ''>('')
const examTime = ref(formatNow())
const needsBuiltInFields = computed(() => !props.uploadFields)

let scanner: DocumentScanner | null = null

function formatNow() {
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}T${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`
}

function handleStage(next: ScannerStage, message: string) {
  // 预览阶段由页面接管状态，避免 stop() 的 idle 覆盖预览提示。
  if (stage.value === 'preview' && next === 'idle') return
  stage.value = next
  statusText.value = message
  if (next === 'error') errorText.value = message
}

function handleError(message: string) {
  errorText.value = message
}

function clearPreview() {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  captured.value = null
}

function handleCapture(outcome: CaptureOutcome) {
  scanner?.stop()
  cameraActive.value = false
  clearPreview()
  previewUrl.value = URL.createObjectURL(outcome.blob)
  captured.value = outcome
  stage.value = 'preview'
  statusText.value = outcome.message ?? '请确认扫描结果'
  emit('captured', outcome)
  if (props.autoUpload) void confirmUpload(outcome)
}

async function ensureScanner() {
  if (!scanner) {
    scanner = new DocumentScanner(
      { autoCapture: autoCapture.value, autoUpload: props.autoUpload },
      { onStage: handleStage, onCapture: handleCapture, onError: handleError },
    )
  }
  if (!ready.value) {
    try {
      await scanner.init()
      ready.value = true
      loadError.value = ''
    } catch (error) {
      loadError.value = error instanceof Error ? error.message : 'OpenCV.js 加载失败'
      throw error
    }
  }
  return scanner
}

async function startScanner() {
  errorText.value = ''
  if (stage.value === 'preview') clearPreview()
  try {
    const instance = await ensureScanner()
    cameraActive.value = true
    await instance.start(videoRef.value!, overlayRef.value)
    syncVideoAspect()
  } catch {
    cameraActive.value = false
  }
}

/** 让取景容器与摄像头画面保持同一宽高比，避免 object-fit 裁切导致高亮框和实际纸张错位。 */
function syncVideoAspect() {
  const video = videoRef.value
  if (video && video.videoWidth > 0 && video.videoHeight > 0) {
    videoAspect.value = video.videoWidth / video.videoHeight
  }
}

function stopScanner() {
  scanner?.stop()
  cameraActive.value = false
  stage.value = 'idle'
  statusText.value = '点击开始扫描'
}

function retake() {
  clearPreview()
  errorText.value = ''
  void startScanner()
}

function toggleAutoCapture(value: string | number | boolean) {
  scanner?.setAutoCapture(Boolean(value))
}

function manualCapture() {
  void scanner?.captureManual()
}

/** 兜底：无法使用摄像头或 OpenCV 时，允许直接选择本地图片进入预览上传。 */
async function loadFallbackFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    ElMessage.warning('请选择 JPG、PNG 等图片文件')
    return
  }
  errorText.value = ''
  const bitmap = await createImageBitmap(file).catch(() => null)
  if (!bitmap) {
    ElMessage.error('无法读取图片，请更换文件重试')
    return
  }
  try {
    clearPreview()
    previewUrl.value = URL.createObjectURL(file)
    captured.value = {
      blob: file,
      warped: false,
      width: bitmap.width,
      height: bitmap.height,
      meta: buildScanMetadata({
        quad: [
          { x: 0, y: 0 }, { x: 1, y: 0 }, { x: 1, y: 1 }, { x: 0, y: 1 },
        ],
        autoCaptured: false,
        stabilityFrames: 0,
        guidePass: false,
        imageWidth: bitmap.width,
        imageHeight: bitmap.height,
      }),
    }
    stage.value = 'preview'
    statusText.value = '请确认扫描结果'
    emit('captured', captured.value)
  } finally {
    bitmap.close()
  }
}

async function confirmUpload(outcome: CaptureOutcome | null = captured.value) {
  if (!outcome || uploading.value) return
  let fields: Record<string, string>
  if (props.uploadFields) {
    fields = props.uploadFields
  } else {
    if (!title.value.trim() || !subject.value) {
      ElMessage.warning('请填写练习标题和学科')
      return
    }
    fields = { title: title.value.trim(), subject: subject.value, examTime: examTime.value }
  }
  uploading.value = true
  errorText.value = ''
  stage.value = 'uploading'
  statusText.value = '正在上传…'
  try {
    const response = await uploadScan(outcome.blob, outcome.meta, {
      url: props.uploadUrl,
      fileField: props.fileField,
      fields,
    })
    stage.value = 'success'
    statusText.value = '上传成功'
    ElMessage.success('上传成功')
    emit('uploaded', response.data)
  } catch (error) {
    const message = extractErrorMessage(error)
    stage.value = 'preview'
    statusText.value = '上传失败，请重试'
    errorText.value = message
  } finally {
    uploading.value = false
  }
}

function extractErrorMessage(error: unknown): string {
  const payload = error as { response?: { data?: { message?: string; msg?: string } }; message?: string } | null
  return payload?.response?.data?.message ?? payload?.response?.data?.msg ?? payload?.message ?? '上传失败，请重试'
}

watch(() => props.autoCapture, value => {
  autoCapture.value = value
  scanner?.setAutoCapture(value)
})

onMounted(() => {
  void ensureScanner().catch(() => { /* 错误已写入 loadError 与状态文案 */ })
})

onBeforeUnmount(() => {
  scanner?.stop()
  scanner = null
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
})
</script>

<template>
  <div class="scanner-page">
    <el-card shadow="never" class="scanner-card">
      <template #header>
        <div class="scanner-heading">
          <h2>试卷扫描</h2>
          <span class="scanner-status" role="status" aria-live="polite">{{ statusText }}</span>
        </div>
      </template>

      <el-alert v-if="loadError" type="error" :closable="false" class="scanner-alert"
        :title="`扫描组件加载失败：${loadError}`" show-icon />

      <!-- 摄像头取景 -->
      <div v-show="!previewUrl" class="scanner-viewport">
        <div class="scanner-frame" :style="frameStyle">
          <video ref="videoRef" class="scanner-video" playsinline muted @loadedmetadata="syncVideoAspect" />
          <canvas ref="overlayRef" class="scanner-overlay" />
          <div v-if="!cameraActive" class="scanner-placeholder">
            <p>{{ loadError ? '扫描组件不可用，可使用下方「手动选择图片」上传。' : '打开摄像头后，将试卷放入引导框内。' }}</p>
          </div>
        </div>
      </div>

      <!-- 摄像头控制 -->
      <div v-if="!previewUrl" class="scanner-controls">
        <el-button v-if="!cameraActive" type="primary" :icon="Camera" :disabled="!!loadError && !ready"
          :loading="stage === 'loading'" @click="startScanner">开始扫描</el-button>
        <template v-else>
          <el-button type="primary" :icon="Camera" :disabled="stage === 'capturing' || stage === 'processing'"
            @click="manualCapture">手动捕获</el-button>
          <el-button :icon="RefreshRight" @click="stopScanner">停止</el-button>
        </template>
        <div class="scanner-options">
          <el-checkbox v-model="autoCapture" :disabled="!ready" @change="toggleAutoCapture">
            自动捕获
          </el-checkbox>
          <el-button link type="primary" :icon="Upload" @click="fallbackInput?.click()">手动选择图片</el-button>
          <input ref="fallbackInput" type="file" accept="image/*" hidden @change="loadFallbackFile" />
        </div>
      </div>

      <!-- 预览确认 -->
      <div v-if="previewUrl" class="scanner-preview">
        <img :src="previewUrl" alt="扫描结果预览" class="scanner-preview-image" />
        <p v-if="captured?.message" class="scanner-warning">{{ captured.message }}</p>
        <el-form v-if="needsBuiltInFields" label-position="top" class="scanner-form" :disabled="uploading">
          <el-form-item label="练习标题">
            <el-input v-model="title" maxlength="60" placeholder="请输入练习标题" />
          </el-form-item>
          <el-form-item label="学段与科目">
            <PracticeSubjectSelect v-model="subject" v-model:stage="schoolStage" />
          </el-form-item>
          <el-form-item label="考试时间">
            <ExamTimeInput v-model="examTime" :disabled="uploading" />
          </el-form-item>
        </el-form>
        <div class="scanner-actions">
          <el-button :disabled="uploading" @click="retake">重拍</el-button>
          <el-button type="primary" :icon="Upload" :loading="uploading || stage === 'uploading'"
            @click="confirmUpload()">确认上传</el-button>
        </div>
      </div>

      <el-alert v-if="errorText" type="error" :closable="false" class="scanner-alert" :title="errorText" show-icon />
    </el-card>
  </div>
</template>

<style scoped>
.scanner-page { max-width: 720px; margin: 0 auto; }
.scanner-card :deep(.el-card__body) { display: grid; gap: 12px; }
.scanner-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.scanner-heading h2 { margin: 0; font-size: 18px; }
.scanner-status { color: var(--el-text-color-secondary); font-size: 13px; }
.scanner-viewport { background: #0a1310; border-radius: 14px; overflow: hidden; display: grid; place-items: center; min-height: 240px; }
.scanner-frame { position: relative; width: 100%; max-width: 100%; aspect-ratio: 3 / 4; background: #101b16; overflow: hidden; margin: 0 auto; }
.scanner-video { display: block; width: 100%; height: 100%; object-fit: contain; }
.scanner-overlay { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }
.scanner-placeholder {
  position: absolute; inset: 0; display: grid; place-items: center; padding: 24px;
  color: #c1d6c7; text-align: center; background: rgb(10 19 16 / 72%); font-size: 14px;
}
.scanner-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.scanner-options { display: flex; align-items: center; gap: 12px; margin-left: auto; flex-wrap: wrap; }
.scanner-preview { display: grid; gap: 12px; }
.scanner-preview-image { display: block; width: 100%; max-height: 62dvh; object-fit: contain; border-radius: 10px; background: #f4f4f5; }
.scanner-warning { margin: 0; color: var(--el-color-warning); font-size: 13px; }
.scanner-actions { display: flex; gap: 10px; flex-wrap: wrap; }
.scanner-form :deep(.el-form-item) { margin-bottom: 12px; }
.scanner-alert { margin: 0; }
@media (max-width: 480px) {
  .scanner-options { margin-left: 0; width: 100%; }
}
</style>
