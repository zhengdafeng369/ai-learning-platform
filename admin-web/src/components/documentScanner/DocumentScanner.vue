<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { ArrowDown, ArrowUp, Camera, Delete, Plus, RefreshRight, Upload } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { buildScanMetadata } from '@/scanner/capture'
import { DocumentScanner as ScannerEngine, type CaptureOutcome } from '@/scanner/DocumentScanner'
import type { ScannerStage } from '@/scanner/types'

/**
 * 拍照上传入口的扫描采集层。
 *
 * 内部改用 src/scanner 的 OpenCV.js 自动找边、稳定抓拍与透视矫正引擎；
 * 扫描结果先在弹窗内形成「已收录页」草稿列表，支持预览、删除、排序与在任意位置插入，
 * 点击「完成」后通过 confirm 事件一次性提交最终有序的 File 列表，避免父列表与草稿不同步。
 */
const props = withDefaults(defineProps<{ disabled?: boolean; capacity?: number; showTrigger?: boolean }>(), {
  capacity: 1,
  showTrigger: true,
})
const emit = defineEmits<{
  confirm: [files: File[]]
  close: []
  diagnostic: [sample: Record<string, string | number | boolean>]
}>()

const open = ref(false)
const videoRef = ref<HTMLVideoElement>()
const overlayRef = ref<HTMLCanvasElement>()
const galleryInput = ref<HTMLInputElement>()
const insertInput = ref<HTMLInputElement>()

const ready = ref(false)
const loadError = ref('')
const stage = ref<ScannerStage>('idle')
const statusText = ref('正在加载扫描组件…')
const errorText = ref('')
const cameraActive = ref(false)
const autoCapture = ref(true)
const videoAspect = ref(0)
const frameStyle = computed(() => (videoAspect.value > 0 ? { aspectRatio: String(videoAspect.value) } : {}))

interface KeptPage {
  id: number
  url: string
  file: File
}

const previewUrl = ref('')
const captured = ref<CaptureOutcome | null>(null)
const keptPages = ref<KeptPage[]>([])
const selectedPage = ref<KeptPage | null>(null)
const reviewMode = ref(false)
/** 下一次收录页的插入位置；为空表示追加到末尾。 */
const insertAt = ref<number | null>(null)
/** 本地图片插入的位置（等待文件选择器返回）。 */
const pendingFileInsert = ref<number | null>(null)
let pageSeq = 0
let engine: ScannerEngine | null = null

const kept = computed(() => keptPages.value.length)
const remaining = computed(() => (Number.isFinite(props.capacity) ? Math.max(0, props.capacity - kept.value) : Number.POSITIVE_INFINITY))
const canKeep = computed(() => !!captured.value && remaining.value > 0)
const selectedIndex = computed(() => (selectedPage.value ? keptPages.value.findIndex(page => page.id === selectedPage.value!.id) : -1))

function handleStage(next: ScannerStage, message: string) {
  // 预览阶段由组件接管状态，避免 stop() 的 idle 覆盖预览提示。
  if (stage.value === 'preview' && next === 'idle') return
  stage.value = next
  statusText.value = message
  if (next === 'error') errorText.value = message
}

function handleCapture(outcome: CaptureOutcome) {
  engine?.stop()
  cameraActive.value = false
  clearPreview()
  previewUrl.value = URL.createObjectURL(outcome.blob)
  captured.value = outcome
  stage.value = 'preview'
  statusText.value = outcome.message ?? '请确认扫描结果'
  emit('diagnostic', {
    source: 'frontend_scanner',
    autoCaptured: outcome.meta.autoCaptured,
    stabilityFrames: outcome.meta.stabilityFrames,
    imageWidth: outcome.meta.imageWidth,
    imageHeight: outcome.meta.imageHeight,
    warped: outcome.warped,
  })
}

function clearPreview() {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  captured.value = null
}

async function ensureEngine() {
  if (!engine) {
    engine = new ScannerEngine(
      { autoCapture: autoCapture.value, autoUpload: false },
      { onStage: handleStage, onCapture: handleCapture, onError: message => { errorText.value = message } },
    )
  }
  if (!ready.value) {
    try {
      await engine.init()
      ready.value = true
      loadError.value = ''
    } catch (error) {
      loadError.value = error instanceof Error ? error.message : 'OpenCV.js 加载失败'
      statusText.value = `${loadError.value}，请刷新重试或改用选择图片。`
      throw error
    }
  }
  return engine
}

function openScanner() {
  if (props.disabled) return
  resetSession()
  open.value = true
  if (ready.value) {
    stage.value = 'idle'
    statusText.value = '点击开始扫描'
    return
  }
  statusText.value = '正在加载扫描组件…'
  stage.value = 'loading'
  void ensureEngine().catch(() => { /* 错误已写入 loadError 与状态文案 */ })
}

function resetSession() {
  engine?.stop()
  cameraActive.value = false
  clearPreview()
  for (const page of keptPages.value) URL.revokeObjectURL(page.url)
  keptPages.value = []
  selectedPage.value = null
  reviewMode.value = false
  insertAt.value = null
  pendingFileInsert.value = null
  errorText.value = ''
  videoAspect.value = 0
}

function closeDialog() {
  open.value = false
  resetSession()
  stage.value = 'idle'
  statusText.value = '正在加载扫描组件…'
  emit('close')
}

/** 完成本次扫描会话，把已收录页按当前顺序一次性交给父列表。 */
function confirmScan() {
  if (!keptPages.value.length) {
    closeDialog()
    return
  }
  emit('confirm', keptPages.value.map(page => page.file))
  closeDialog()
}

/** 让取景容器与摄像头画面保持同一宽高比，避免裁切导致高亮框和实际纸张错位。 */
function syncVideoAspect() {
  const video = videoRef.value
  if (video && video.videoWidth > 0 && video.videoHeight > 0) {
    videoAspect.value = video.videoWidth / video.videoHeight
  }
}

async function startCamera() {
  errorText.value = ''
  if (stage.value === 'preview') clearPreview()
  try {
    const instance = await ensureEngine()
    await nextTick()
    cameraActive.value = true
    await instance.start(videoRef.value!, overlayRef.value)
    syncVideoAspect()
  } catch {
    cameraActive.value = false
  }
}

function stopCamera() {
  engine?.stop()
  cameraActive.value = false
  stage.value = 'idle'
  statusText.value = '点击开始扫描'
}

function manualCapture() {
  void engine?.captureManual()
}

function toggleAutoCapture(value: string | number | boolean) {
  engine?.setAutoCapture(Boolean(value))
}

function retake() {
  clearPreview()
  errorText.value = ''
  void startCamera()
}

/** 兜底：无法使用摄像头或 OpenCV 时，允许直接选择本地图片进入预览收录。 */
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
  } finally {
    bitmap.close()
  }
}

function keepScan() {
  if (!captured.value || remaining.value <= 0) return
  const file = new File([captured.value.blob], `扫描-${Date.now()}.jpg`, { type: 'image/jpeg' })
  const url = previewUrl.value || URL.createObjectURL(file)
  previewUrl.value = ''
  captured.value = null
  const page: KeptPage = { id: ++pageSeq, url, file }
  const at = Math.min(insertAt.value ?? keptPages.value.length, keptPages.value.length)
  keptPages.value.splice(at, 0, page)
  insertAt.value = null
  if (remaining.value <= 0) {
    confirmScan()
    return
  }
  // 展示已收录列表，可预览、删除、排序或继续插入后再完成。
  selectedPage.value = null
  reviewMode.value = true
  stage.value = 'preview'
  statusText.value = `已收录 ${kept.value} 页，可预览确认后继续扫描或完成`
}

function continueScanning() {
  insertAt.value = null
  pendingFileInsert.value = null
  reviewMode.value = false
  selectedPage.value = null
  void startCamera()
}

function previewKeptPage(page: KeptPage) {
  selectedPage.value = page
}

function removeKeptPage(index: number) {
  if (index < 0 || index >= keptPages.value.length) return
  const [page] = keptPages.value.splice(index, 1)
  if (selectedPage.value?.id === page.id) selectedPage.value = null
  URL.revokeObjectURL(page.url)
  if (!keptPages.value.length) {
    reviewMode.value = false
    selectedPage.value = null
    stage.value = 'idle'
    statusText.value = '点击开始扫描'
    return
  }
  statusText.value = `已收录 ${kept.value} 页，可预览确认后继续扫描或完成`
}

function moveKeptPage(index: number, offset: number) {
  const target = index + offset
  if (target < 0 || target >= keptPages.value.length) return
  const pages = [...keptPages.value]
  ;[pages[index], pages[target]] = [pages[target], pages[index]]
  keptPages.value = pages
}

function insertScanAt(index: number) {
  if (remaining.value <= 0) return
  insertAt.value = index
  pendingFileInsert.value = null
  reviewMode.value = false
  selectedPage.value = null
  void startCamera()
}

function insertLocalAt(index: number) {
  if (remaining.value <= 0) return
  pendingFileInsert.value = index
  insertInput.value?.click()
}

function onInsertFiles(event: Event) {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? [])
  input.value = ''
  const at = Math.min(pendingFileInsert.value ?? keptPages.value.length, keptPages.value.length)
  pendingFileInsert.value = null
  const images = picked.filter(file => file.type.startsWith('image/'))
  if (images.length < picked.length) ElMessage.warning('已忽略非图片文件')
  if (!images.length) return
  const room = Number.isFinite(remaining.value) ? Math.min(images.length, remaining.value) : images.length
  if (images.length > room) ElMessage.warning(`最多还能收录 ${room} 页，已忽略多余图片`)
  const pages = images.slice(0, room).map(file => ({ id: ++pageSeq, url: URL.createObjectURL(file), file }))
  keptPages.value.splice(at, 0, ...pages)
  selectedPage.value = null
  reviewMode.value = true
  stage.value = 'preview'
  statusText.value = `已收录 ${kept.value} 页，可预览确认后继续扫描或完成`
}

function onInsertCommand(index: number, command: string) {
  const at = command.endsWith('after') ? index + 1 : index
  if (command.startsWith('scan')) insertScanAt(at)
  else insertLocalAt(at)
}

onBeforeUnmount(() => {
  engine?.stop()
  engine = null
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  for (const page of keptPages.value) URL.revokeObjectURL(page.url)
})

defineExpose({ open: openScanner })
</script>

<template>
  <el-button v-if="showTrigger" :icon="Camera" :disabled="disabled" @click="openScanner">拍照扫描</el-button>
  <el-dialog :model-value="open" title="扫描纸张" class="paper-scan-dialog" width="min(680px, 96vw)" top="3vh"
    append-to-body :close-on-click-modal="false" @update:model-value="(value: boolean) => { if (!value) closeDialog() }">
    <div class="scanner" :class="{ 'scanner-live': cameraActive }" :aria-busy="stage === 'capturing' || stage === 'processing'">
      <input ref="galleryInput" type="file" accept="image/*" hidden @change="loadFallbackFile" />
      <input ref="insertInput" type="file" accept="image/*" multiple hidden @change="onInsertFiles" />
      <div class="scan-head">
        <span class="scan-status" role="status" aria-live="polite">{{ statusText }}</span>
        <span v-if="kept > 0" class="scan-kept">已收录 {{ kept }} 页</span>
      </div>
      <template v-if="reviewMode">
        <div v-if="selectedPage" class="scan-review">
          <img class="scan-result" :src="selectedPage.url" :alt="`已收录第 ${selectedIndex + 1} 页`" />
          <div class="scanner-actions">
            <el-button @click="selectedPage = null">返回列表</el-button>
            <el-button type="danger" plain :icon="Delete" @click="removeKeptPage(selectedIndex)">删除本页</el-button>
            <el-button type="success" @click="confirmScan">完成</el-button>
          </div>
        </div>
        <div v-else class="scan-review">
          <div class="scan-pages">
            <div v-for="(page, index) in keptPages" :key="page.id" class="scan-page">
              <button type="button" class="scan-page-thumb" :aria-label="`预览第 ${index + 1} 页`"
                @click="previewKeptPage(page)">
                <img :src="page.url" :alt="`第 ${index + 1} 页缩略图`" />
                <span class="scan-page-no">第 {{ index + 1 }} 页</span>
              </button>
              <div class="scan-page-ops">
                <el-button circle size="small" :icon="ArrowUp" :disabled="index === 0" aria-label="上移" title="上移"
                  @click="moveKeptPage(index, -1)" />
                <el-button circle size="small" :icon="ArrowDown" :disabled="index === keptPages.length - 1"
                  aria-label="下移" title="下移" @click="moveKeptPage(index, 1)" />
                <el-dropdown trigger="click" :disabled="remaining <= 0"
                  @command="(command: string) => onInsertCommand(index, command)">
                  <el-button circle size="small" :icon="Plus" :disabled="remaining <= 0" aria-label="在此页插入"
                    title="在此页插入" />
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="scan-before">在本页前拍照插入</el-dropdown-item>
                      <el-dropdown-item command="scan-after">在本页后拍照插入</el-dropdown-item>
                      <el-dropdown-item command="local-before" divided>在本页前选本地图片</el-dropdown-item>
                      <el-dropdown-item command="local-after">在本页后选本地图片</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
                <el-button circle size="small" type="danger" plain :icon="Delete" aria-label="删除本页" title="删除本页"
                  @click="removeKeptPage(index)" />
              </div>
            </div>
          </div>
          <div class="scanner-actions">
            <el-button type="primary" :icon="Camera" :disabled="remaining <= 0" @click="continueScanning">继续扫描</el-button>
            <el-button :icon="Upload" :disabled="remaining <= 0" @click="insertLocalAt(keptPages.length)">上传本地图片</el-button>
            <el-button type="success" @click="confirmScan">完成</el-button>
          </div>
        </div>
      </template>
      <template v-else>
        <div v-show="!previewUrl" class="scan-viewport">
          <div v-show="cameraActive" class="camera-frame" :style="frameStyle">
            <video ref="videoRef" playsinline muted @loadedmetadata="syncVideoAspect" />
            <canvas ref="overlayRef" class="camera-overlay" />
          </div>
          <p v-if="!cameraActive" class="scan-camera-placeholder" role="status">
            {{ loadError || '打开摄像头后，将试卷放入引导框内，稳定后自动抓拍。' }}
          </p>
        </div>
        <div v-if="!previewUrl" class="scanner-actions">
          <el-button v-if="!cameraActive" type="primary" :icon="Camera" :loading="stage === 'loading'"
            :disabled="!!loadError && !ready" @click="startCamera">开始扫描</el-button>
          <template v-else>
            <el-button type="primary" :icon="Camera" :disabled="stage === 'capturing' || stage === 'processing'"
              @click="manualCapture">手动捕获</el-button>
            <el-button :icon="RefreshRight" @click="stopCamera">停止</el-button>
          </template>
          <el-checkbox v-model="autoCapture" :disabled="!ready" @change="toggleAutoCapture">自动捕获</el-checkbox>
          <el-button link type="primary" :icon="Upload" @click="galleryInput?.click()">选择图片</el-button>
          <el-button v-if="kept > 0" type="success" @click="confirmScan">完成</el-button>
        </div>
        <template v-else>
          <img class="scan-result" :src="previewUrl" alt="裁边及透视校正后的扫描件" />
          <p v-if="captured?.message" class="scan-warnings" role="alert">{{ captured.message }}</p>
          <div class="scanner-actions">
            <el-button :disabled="stage === 'processing'" @click="retake">重拍</el-button>
            <el-button type="primary" :icon="Upload" :disabled="!canKeep" @click="keepScan">收录本页</el-button>
            <el-button v-if="kept > 0" type="success" @click="confirmScan">完成</el-button>
          </div>
        </template>
      </template>
      <el-alert v-if="errorText" :title="errorText" type="warning" :closable="false" />
    </div>
  </el-dialog>
</template>

<style scoped>
.scanner { display: grid; gap: 12px; }
.scanner p { margin: 0; }
.scan-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.scan-status { color: #4b5563; font-size: 13px; }
.scan-kept { color: #287653; font-size: 13px; font-weight: 600; }
.scanner-live { color: #f2fbf4; }
.scanner-live .scan-status { color: #c1d6c7; }
.scan-viewport { background: #0a1310; border: 1px solid #263e31; border-radius: 14px; display: grid; place-items: center; min-height: 200px; overflow: hidden; }
.camera-frame { position: relative; width: 100%; max-width: 100%; aspect-ratio: 3 / 4; margin: auto; overflow: hidden; background: #101b16; }
.camera-frame video { display: block; width: 100%; height: 100%; object-fit: contain; }
.camera-overlay { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }
.scan-camera-placeholder { text-align: center; max-width: 30ch; padding: 20px 16px; color: #c1d6c7; }
.scan-result { display: block; width: auto; max-width: 100%; max-height: 50dvh; margin: auto; border-radius: 8px; background: #f4f4f5; }
.scan-warnings { padding-inline-start: 20px; color: var(--el-color-warning-dark-2); }
.scanner-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.scanner-actions :deep(.el-button) { margin: 0; min-height: 42px; }
.scanner-actions :deep(.el-checkbox) { margin-right: 0; }
.scan-review { display: grid; gap: 12px; }
.scan-pages { display: grid; grid-template-columns: repeat(auto-fill, minmax(120px, 1fr)); gap: 10px; max-height: 50dvh; overflow-y: auto; padding: 2px; }
.scan-page { display: grid; gap: 6px; padding: 6px; border: 1px solid #d1d5db; border-radius: 10px; background: #f9fafb; }
.scan-page-thumb { display: grid; gap: 4px; justify-items: center; padding: 0; border: 0; background: transparent; cursor: pointer; font-size: 12px; color: #374151; }
.scan-page-thumb img { display: block; width: 100%; aspect-ratio: 3 / 4; object-fit: cover; border-radius: 6px; background: #fff; }
.scan-page-no { font-size: 12px; color: #374151; }
.scan-page-ops { display: flex; justify-content: center; gap: 4px; }
.scan-page-ops :deep(.el-button) { margin: 0; width: 28px; height: 28px; }
</style>
