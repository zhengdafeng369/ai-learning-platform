<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { Camera, Picture, RefreshLeft, Setting } from '@element-plus/icons-vue'
import { detectInkBounds } from './inkBounds'
import { detectPaperEdges } from './paperEdges'
import { createPaperStability, defaultCorners, detectPaper, distance, validPaper, visibleCameraCrop, type Corners } from './paperGeometry'
import { captureCanvas, cleanPaperLighting, jpegFile, scannedPageWarnings, straightenPaper, rotateScan } from './scanImage'

const props = withDefaults(defineProps<{ disabled?: boolean; capacity?: number }>(), { capacity: 1 })
const emit = defineEmits<{ scanned: [file: File]; diagnostic: [sample: Record<string, string | number | boolean>] }>()
let lastDiagnostic = 0
let usingInkBounds = false
let focusCapability = 'unavailable'
function diagnostic(sample: Record<string, string | number | boolean>) {
  emit('diagnostic', sample)
}
const open = ref(false)
const video = ref<HTMLVideoElement>()
const picker = ref<HTMLInputElement>()
const gallery = ref<HTMLInputElement>()
const editor = ref<HTMLElement>()
const stage = ref<'camera' | 'trim' | 'preview' | 'review'>('camera')
const cameraReady = ref(false)
const settingsOpen = ref(false)
const pageTarget = ref<'whole' | 'left' | 'right'>('whole')
const busy = ref(false)
const automatic = ref(true)
const cameraRatio = ref(1)
const fillPreview = ref(true)
const continuous = ref(true)
const enhance = ref(true)
const pages = ref<{ file: File; url: string }[]>([])
const pageLimit = ref(1)
const waitingForNextPage = ref(false)
let paperAbsentSince: number | null = null
let lastTrackingDiagnostic = 0
const corners = ref<Corners>(defaultCorners())
const guide = ref<Corners | null>(null)
const liveEditor = ref<HTMLElement>()
const heldGuide = ref<Corners | null>(null)
const liveGuide = computed(() => heldGuide.value ?? guide.value)
const detectionHint = ref('')
const error = ref('')
const resultUrl = ref('')
const sourceUrl = ref('')
const warnings = ref<string[]>([])
let original: HTMLCanvasElement | undefined
let result: File | undefined
let stream: MediaStream | undefined
let timer: number | undefined
let generation = 0
const stability = createPaperStability()

const polygon = (points: Corners) => `polygon(${points.map(p => `${p.x * 100}% ${p.y * 100}%`).join(',')})`
const secureCameraPage = window.isSecureContext && (location.protocol === 'https:'
  || ['localhost', '127.0.0.1', '[::1]'].includes(location.hostname))
const canKeep = computed(() => stage.value === 'preview' && !!resultUrl.value && !warnings.value.length && !busy.value)

function stopCamera() {
  window.clearInterval(timer)
  cameraReady.value = false
  stream?.getTracks().forEach(track => track.stop())
  stream = undefined
  if (video.value) video.value.srcObject = null
  stability.reset()
  guide.value = null
  heldGuide.value = null
}

function clearImages() {
  for (const url of [sourceUrl.value, resultUrl.value]) if (url) URL.revokeObjectURL(url)
  sourceUrl.value = ''
  resultUrl.value = ''
  if (original) original.width = original.height = 0
  original = undefined
  result = undefined
}

function closeScanner() {
  generation++
  open.value = false
  busy.value = false
  stopCamera()
  clearImages()
  pages.value.forEach(page => URL.revokeObjectURL(page.url))
  pages.value = []
  waitingForNextPage.value = false
  paperAbsentSince = null
}
onBeforeUnmount(closeScanner)

// 左右页模式只在选定区域找边。取景边缘仍需留白，避免把半张试卷自动当成整页。
function targetBounds(width: number) {
  const left = pageTarget.value === 'right' ? Math.floor(width * .45) : 0
  const right = pageTarget.value === 'left' ? Math.ceil(width * .55) : width
  return { left, right }
}

function targetCrop(): Corners {
  const { left, right } = targetBounds(100)
  return defaultCorners().map(point => ({ x: (left + point.x * (right - left)) / 100, y: point.y })) as Corners
}

function selectPageTarget(target: typeof pageTarget.value) {
  if (pageTarget.value === target || busy.value) return
  pageTarget.value = target
  guide.value = null
  heldGuide.value = null
  stability.reset()
  // 显式切换目标页表示用户已选下一页，独立于普通的换页检测。
  waitingForNextPage.value = false
}

/** 取样和保存都使用当前取景中的同一区域，使取景框和扫描件重合。 */
function captureVisibleVideo(element: HTMLVideoElement, limit: number) {
  const frame = liveEditor.value?.getBoundingClientRect()
  const crop = visibleCameraCrop(element.videoWidth, element.videoHeight, frame?.width ?? 0, frame?.height ?? 0)
  const scale = Math.min(1, limit / Math.max(crop.width, crop.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, Math.round(crop.width * scale))
  canvas.height = Math.max(1, Math.round(crop.height * scale))
  canvas.getContext('2d', { willReadFrequently: true })!.drawImage(
    element, crop.x, crop.y, crop.width, crop.height, 0, 0, canvas.width, canvas.height,
  )
  return canvas
}

function updateCameraRatio(element: HTMLVideoElement) {
  if (!element.videoWidth || !element.videoHeight) return
  const ratio = element.videoWidth / element.videoHeight
  if (Math.abs(cameraRatio.value - ratio) < .0001) return
  cameraRatio.value = ratio
  guide.value = null
  resetLiveGuide()
}

function lockLiveGuide() {
  if (!heldGuide.value) heldGuide.value = (guide.value ?? targetCrop()).map(point => ({ ...point })) as Corners
}

function resetLiveGuide() {
  heldGuide.value = null
  stability.reset()
}

function togglePreviewSize() {
  fillPreview.value = !fillPreview.value
  guide.value = null
  resetLiveGuide()
}

function readFrame(source: CanvasImageSource, width: number, height: number, useTarget = true) {
  const sample = source instanceof HTMLVideoElement
    ? captureVisibleVideo(source, 216) : captureCanvas(source, width, height, 216)
  const context = sample.getContext('2d')!
  const { left, right } = useTarget ? targetBounds(sample.width) : { left: 0, right: sample.width }
  try {
    const pixels = context.getImageData(left, 0, right - left, sample.height)
    const region = detectPaper(pixels)
    const edges = region ? null : detectPaperEdges(pixels)
    const edgePage = edges && validPaper(edges)
      && edges.every(point => point.x >= .025 && point.y >= .025 && point.x <= .975 && point.y <= .975)
      ? edges : null
    const live = source instanceof HTMLVideoElement
    const ink = live && !region && !edgePage ? detectInkBounds(pixels) : null
    if (live && usingInkBounds !== !!ink) {
      usingInkBounds = !!ink
      stability.reset()
    }
    const detected = region ?? edgePage ?? ink
    if (source instanceof HTMLVideoElement && Date.now() - lastDiagnostic > 1450) {
      lastDiagnostic = Date.now()
      let min = 255, max = 0
      for (let i = 0; i < pixels.data.length; i += 32) {
        const light = pixels.data[i]!
        min = Math.min(min, light)
        max = Math.max(max, light)
      }
      diagnostic({ width, height, detected: !!detected, focus: focusCapability,
        contrast: max - min, camera: true, top: detected?.slice(0, 2).flatMap(p => [p.x.toFixed(3), p.y.toFixed(3)]).join(',') ?? '', stage: region ? 'area-outline' : edgePage ? 'line-outline' : ink ? 'ink-outline' : stage.value })
    }
    return detected?.map(point => ({
      x: (left + point.x * (right - left - 1)) / (sample.width - 1), y: point.y,
    })) as Corners | undefined ?? null
  } finally { sample.width = sample.height = 0 }
}

function trackPaper() {
  const element = video.value
  if (!element?.videoWidth || element.readyState < 2 || stage.value !== 'camera' || busy.value) return
  if (heldGuide.value) {
    detectionHint.value = '边框已锁定。确认内容完整后按快门。'
    return
  }
  const current = readFrame(element, element.videoWidth, element.videoHeight)
  const displayed = guide.value
  // 只平滑相邻的小幅抖动，移动纸张或失去纸边时立即更新取景提示。
  const near = current && displayed && current.every((point, index) => distance(point, displayed[index]!) < .035)
  guide.value = near ? current.map((point, index) => {
    const prior = displayed[index]!
    return { x: prior.x * .4 + point.x * .6, y: prior.y * .4 + point.y * .6 }
  }) as Corners : current
  if (waitingForNextPage.value) {
    // 翻页过程会短暂丢边。持续空镜头后才自动解锁，也可以主动确认已翻页。
    const now = performance.now()
    paperAbsentSince = current ? null : paperAbsentSince ?? now
    if (paperAbsentSince !== null && now - paperAbsentSince >= 1600) resumeNextPage('paper-removed')
    return
  }
  const now = performance.now()
  const tracked = stability.observe(current, now)
  if (now - lastTrackingDiagnostic >= 1400) {
    lastTrackingDiagnostic = now
    diagnostic({ stage: 'paper-stability', detected: !!current, stable: tracked.count })
  }
  detectionHint.value = current
    ? (automatic.value ? `已找到扫描范围，保持稳定 · ${Math.min(tracked.count, 5)}/5` : '已找到扫描范围，可按快门。')
    : '请让要扫描的文字和图形进入画面，系统会自动框选。'
  if (current && tracked.ready && automatic.value) {
    diagnostic({ stage: 'auto-shutter', stable: tracked.count })
    void takePhoto(true)
  }
}

/** 纸边一直在镜头内时，用户可以确认已经换页，再重新累计稳定帧。 */
function resumeNextPage(reason: 'paper-removed' | 'confirmed') {
  waitingForNextPage.value = false
  paperAbsentSince = null
  stability.reset()
  detectionHint.value = '请对准下一页。'
  diagnostic({ stage: `next-page-${reason}` })
}

function openScanner() {
  if (document.activeElement instanceof HTMLElement) document.activeElement.blur()
  pageTarget.value = 'whole'
  pageLimit.value = Math.max(1, props.capacity)
  continuous.value = pageLimit.value > 1
  void startCamera()
}

async function startCamera() {
  const token = ++generation
  stopCamera()
  clearImages()
  open.value = true
  busy.value = false
  stage.value = 'camera'
  settingsOpen.value = false
  warnings.value = []
  error.value = ''
  detectionHint.value = '正在打开后置摄像头…'
  diagnostic({ stage: 'camera-request' })
  if (!secureCameraPage) {
    diagnostic({ camera: false, stage: 'not-secure' })
    detectionHint.value = ''
    error.value = '当前用的是 HTTP 地址。请用 HTTPS 打开五彩石，才能在取景时自动找纸边和拍摄。也可以先拍一张，再选照片裁边和校正。'
    return
  }
  if (!navigator.mediaDevices?.getUserMedia) {
    diagnostic({ camera: false, stage: 'camera-api-unavailable' })
    detectionHint.value = ''
    error.value = '当前浏览器无法打开网页内相机。请用手机系统浏览器打开，或先拍照再裁边和校正。'
    return
  }
  try {
    const device = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: 'environment' }, width: { ideal: 2160 }, height: { ideal: 2880 } },
      audio: false,
    })
    if (token !== generation) { device.getTracks().forEach(track => track.stop()); return }
    stream = device
    const track = device.getVideoTracks()[0]
    // 浏览器公开连续对焦时使用设备能力；不支持时保留设备自己的对焦模式。
    focusCapability = 'unavailable'
    try {
      const capabilities = track?.getCapabilities?.() as (MediaTrackCapabilities & { focusMode?: string[] }) | undefined
      focusCapability = capabilities?.focusMode?.join(',') || 'unavailable'
      if (track && capabilities?.focusMode?.includes('continuous')) {
        const focus: MediaTrackConstraintSet & { focusMode: string } = { focusMode: 'continuous' }
        void track.applyConstraints({ advanced: [focus] }).then(
          () => diagnostic({ stage: 'focus-request-accepted' }),
          () => diagnostic({ stage: 'focus-request-rejected' }),
        )
      }
    } catch {
      diagnostic({ stage: 'focus-query-failed' })
    }
    await nextTick()
    const element = video.value
    if (!element) throw new Error('摄像头预览不可用')
    element.srcObject = device
    await element.play()
    if (token !== generation) return
    updateCameraRatio(element)
    cameraReady.value = true
    diagnostic({ camera: true, stage: 'video-playing', width: element.videoWidth, height: element.videoHeight })
    timer = window.setInterval(trackPaper, 280)
  } catch (cause) {
    if (token !== generation) return
    stopCamera()
    detectionHint.value = ''
    const reason = cause instanceof Error ? cause.name : ''
    diagnostic({ camera: false, stage: reason })
    const messages: Record<string, string> = {
      NotAllowedError: '该网站的相机权限未允许。请在 Safari 的网站设置中允许相机，再点重试。',
      NotFoundError: '浏览器没有检测到可用摄像头。请使用手机 Safari 打开此网页。',
      NotReadableError: '浏览器已找到摄像头，但无法读取画面。请关闭正在使用相机的应用或其他标签页后重试。',
      OverconstrainedError: '当前浏览器无法按所选参数启动相机。请切换到 Safari 后重试。',
      SecurityError: '当前浏览器限制了网页相机。请在 Safari 中直接打开五彩石的 HTTPS 地址。',
    }
    error.value = messages[reason] ?? '无法启动相机预览。请在 Safari 中直接打开 HTTPS 地址，并检查网站的相机权限。'
  }
}

async function showCrop(source: HTMLCanvasElement, detected: Corners | null, token: number, useTarget = true) {
  if (token !== generation) { source.width = source.height = 0; return }
  clearImages()
  original = source
  corners.value = detected ?? (useTarget ? targetCrop() : defaultCorners())
  const photo = await jpegFile(source)
  if (token !== generation) return
  sourceUrl.value = URL.createObjectURL(photo)
  stage.value = 'trim'
  detectionHint.value = detected ? '请核对四角，避免把题干或答案裁掉。' : '未能自动找到纸边，请拖动四角，让整张纸都在框内。'
}

async function takePhoto(autoCapture = false) {
  const element = video.value
  if (!element?.videoWidth || busy.value) return
  const token = generation
  busy.value = true
  error.value = ''
  try {
    if (autoCapture && (!guide.value || heldGuide.value)) return
    const bounds = liveGuide.value
    if (!bounds) {
      detectionHint.value = '还没找到扫描范围，请把要扫描的内容移到画面中央。'
      return
    }
    if (!validPaper(bounds)) throw new Error('取景框太小或四角交叉，请调整后再拍。')
    if (!autoCapture) diagnostic({ stage: 'manual-shutter' })
    const source = captureVisibleVideo(element, 3200)
    clearImages()
    original = source
    corners.value = bounds
    // 字迹框可能来自画面内的部分试卷，先展示结果，避免连续扫描误收录截断内容。
    await processScan(source, token, !usingInkBounds && continuous.value && pages.value.length < pageLimit.value)
  } catch (cause) {
    if (token === generation) error.value = cause instanceof Error ? cause.message : '拍摄失败，请重拍。'
  } finally { if (token === generation) busy.value = false }
}

async function loadPhoto(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || busy.value || pages.value.length >= pageLimit.value) return
  const token = ++generation
  stopCamera()
  detectionHint.value = '正在读取照片…'
  busy.value = true
  error.value = ''
  try {
    if (!file.size || file.size > 20 * 1024 * 1024) throw new Error('照片为空或超过 20 MB，请重新选择。')
    const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' }).catch(() => {
      throw new Error('无法读取照片，请使用系统相机或选择 JPG、PNG 图片。')
    })
    try {
      if (token !== generation) return
      const bounds = readFrame(bitmap, bitmap.width, bitmap.height, false)
      await showCrop(captureCanvas(bitmap, bitmap.width, bitmap.height, 2600), bounds, token, false)
    } finally { bitmap.close() }
  } catch (cause) {
    if (token === generation) {
      detectionHint.value = ''
      error.value = cause instanceof Error ? cause.message : '照片读取失败。'
    }
  } finally { if (token === generation) busy.value = false }
}

function moveCorner(index: number, event: PointerEvent) {
  const live = stage.value === 'camera'
  const frame = live ? liveEditor.value : editor.value
  if (busy.value || !frame || !(event.currentTarget as HTMLElement).hasPointerCapture(event.pointerId)) return
  if (live) lockLiveGuide()
  const rect = frame.getBoundingClientRect()
  const clamp = (n: number) => Math.max(0, Math.min(1, n))
  const points = live ? heldGuide.value! : corners.value
  points[index] = { x: clamp((event.clientX - rect.left) / rect.width), y: clamp((event.clientY - rect.top) / rect.height) }
}

function nudgeCorner(index: number, event: KeyboardEvent) {
  const step = .01
  const moves: Record<string, [number, number]> = { ArrowLeft: [-step, 0], ArrowRight: [step, 0],
    ArrowUp: [0, -step], ArrowDown: [0, step] }
  const move = moves[event.key]
  if (!move || busy.value) return
  event.preventDefault()
  const live = stage.value === 'camera'
  if (live) lockLiveGuide()
  const points = live ? heldGuide.value! : corners.value
  const point = points[index]!
  const clamp = (n: number) => Math.max(0, Math.min(1, n))
  points[index] = { x: clamp(point.x + move[0]), y: clamp(point.y + move[1]) }
}

async function preview() {
  if (!original || busy.value) return
  error.value = ''
  if (!validPaper(corners.value)) { error.value = '纸张边框交叉或范围太小，请调整四角。'; return }
  const token = generation
  busy.value = true
  const source = original
  try {
    await processScan(source, token, false)
  } catch (cause) {
    if (token === generation) error.value = cause instanceof Error ? cause.message : '扫描失败，请重拍。'
  } finally {
    if (token === generation) busy.value = false
  }
}

async function processScan(source: HTMLCanvasElement, token: number, collectAutomatically: boolean) {
  await nextTick()
  await new Promise<void>(resolve => window.requestAnimationFrame(() => window.requestAnimationFrame(() => resolve())))
  if (token !== generation) return
  const corrected = straightenPaper(source, corners.value)
  try {
    const notices = scannedPageWarnings(corrected)
    if (enhance.value) cleanPaperLighting(corrected)
    const file = await jpegFile(corrected)
    if (token !== generation) return
    diagnostic({ stage: notices.length ? 'scan-quality-rejected' : 'scan-quality-accepted' })
    if (collectAutomatically && notices.length === 0) {
      collectPage(file)
      return
    }
    if (!sourceUrl.value && !cameraReady.value) {
      const photo = await jpegFile(source)
      if (token !== generation) return
      sourceUrl.value = URL.createObjectURL(photo)
      detectionHint.value = '请核对四角，避免裁掉题干或答案。'
    }
    if (resultUrl.value) URL.revokeObjectURL(resultUrl.value)
    resultUrl.value = URL.createObjectURL(file)
    result = file
    warnings.value = notices
    stage.value = 'preview'
  } finally { corrected.width = corrected.height = 0 }
}

function collectPage(file: File) {
  if (pages.value.length >= pageLimit.value) return
  pages.value.push({ file, url: URL.createObjectURL(file) })
  diagnostic({ stage: 'page-collected' })
  clearImages()
  heldGuide.value = null
  waitingForNextPage.value = true
  paperAbsentSince = null
  stability.reset()
  detectionHint.value = '本页已收录。翻页后可点「扫描下一页」。'
  if (pages.value.length >= pageLimit.value || !continuous.value) {
    showBatch()
  } else if (cameraReady.value) {
    stage.value = 'camera'
  } else {
    void startCamera()
  }
}

function keepScan() {
  if (canKeep.value && result) collectPage(result)
}

function showBatch() {
  stopCamera()
  clearImages()
  stage.value = 'review'
}

function retake() {
  if (!cameraReady.value) { void startCamera(); return }
  clearImages()
  stability.reset()
  heldGuide.value = null
  waitingForNextPage.value = true
  paperAbsentSince = null
  error.value = ''
  stage.value = 'camera'
  detectionHint.value = '调整光线和对焦后，点「拍摄」重新扫描。'
}

function removePage(index: number) {
  const [removed] = pages.value.splice(index, 1)
  if (removed) URL.revokeObjectURL(removed.url)
}

async function turnPage(index?: number) {
  const current = index === undefined ? result : pages.value[index]?.file
  if (!current || busy.value) return
  const token = generation
  busy.value = true
  error.value = ''
  try {
    const file = await rotateScan(current)
    if (token !== generation) return
    if (index === undefined) {
      URL.revokeObjectURL(resultUrl.value)
      result = file
      resultUrl.value = URL.createObjectURL(file)
      return
    }
    const page = pages.value[index]
    if (!page || page.file !== current) return
    URL.revokeObjectURL(page.url)
    pages.value[index] = { file, url: URL.createObjectURL(file) }
  } catch {
    if (token === generation) error.value = '无法旋转此页，请重试。'
  } finally { if (token === generation) busy.value = false }
}

function finishBatch() {
  const confirmed = pages.value.slice(0, props.capacity).map(page => page.file)
  if (!confirmed.length || busy.value) return
  confirmed.forEach(file => emit('scanned', file))
  closeScanner()
}
</script>

<template>
  <el-button :icon="Camera" :disabled="disabled" @click="openScanner">拍照扫描</el-button>
  <el-dialog :model-value="open" title="扫描纸张" class="paper-scan-dialog" :class="{ 'paper-scan-live': stage === 'camera' }" width="min(680px, 96vw)" top="3vh"
    append-to-body :close-on-click-modal="false" @update:model-value="closeScanner">
    <div class="scanner" :class="{ 'scanner-live': stage === 'camera' }" :aria-busy="busy">
      <input ref="picker" type="file" accept="image/*" capture="environment" hidden @change="loadPhoto" />
      <input ref="gallery" type="file" accept="image/*" hidden @change="loadPhoto" />
      <div v-show="stage === 'camera'" class="scan-mode">
        <div v-if="pageLimit > 1" class="scan-mode-choice" role="group" aria-label="扫描模式">
          <button type="button" :aria-pressed="!continuous" :disabled="busy" @click="continuous = false">单页</button>
          <button type="button" :aria-pressed="continuous" :disabled="busy" @click="continuous = true">多页</button>
        </div>
        <div v-if="cameraReady" class="scan-mode-choice" role="group" aria-label="选择要扫描的页面">
          <button type="button" :aria-pressed="pageTarget === 'whole'" :disabled="busy" @click="selectPageTarget('whole')">整张</button>
          <button type="button" :aria-pressed="pageTarget === 'left'" :disabled="busy" @click="selectPageTarget('left')">左页</button>
          <button type="button" :aria-pressed="pageTarget === 'right'" :disabled="busy" @click="selectPageTarget('right')">右页</button>
        </div>
        <button type="button" class="scan-text-button" :aria-expanded="settingsOpen"
          aria-label="扫描设置" @click="settingsOpen = !settingsOpen"><el-icon><Setting /></el-icon>设置</button>
      </div>
      <div v-show="stage === 'camera'" class="scan-viewport" :class="{ 'scan-viewport-fill': fillPreview }">
        <div v-show="cameraReady" ref="liveEditor" class="camera-frame" :style="{ '--camera-ratio': cameraRatio }">
          <video ref="video" playsinline muted @resize="updateCameraRatio($event.currentTarget as HTMLVideoElement)" />
          <svg class="camera-overlay" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
            <path d="M33.3 0V100 M66.7 0V100 M0 33.3H100 M0 66.7H100" fill="none"
              stroke="rgba(255,255,255,.28)" vector-effect="non-scaling-stroke" />
            <rect v-if="pageTarget === 'left'" x="55" y="0" width="45" height="100" fill="#06120b" opacity=".48" />
            <rect v-if="pageTarget === 'right'" x="0" y="0" width="45" height="100" fill="#06120b" opacity=".48" />
            <polygon v-if="liveGuide" :points="liveGuide.map(p => `${p.x * 100},${p.y * 100}`).join(' ')"
              fill="rgba(133,230,173,.10)" stroke="#a5f1c4" stroke-width="2" vector-effect="non-scaling-stroke" />
          </svg>
          <button v-for="(point, index) in heldGuide ?? []" :key="index" type="button" class="corner live-corner"
            :aria-label="`取景框第 ${index + 1} 角`" :style="{ left: point.x * 100 + '%', top: point.y * 100 + '%' }"
            @pointerdown="lockLiveGuide(); ($event.currentTarget as HTMLElement).setPointerCapture($event.pointerId)"
            @pointermove="moveCorner(index, $event)" @keydown="nudgeCorner(index, $event)" />

        </div>
        <button v-if="cameraReady" type="button" class="scan-preview-size scan-text-button" :disabled="busy"
          @click="togglePreviewSize">{{ fillPreview ? '完整视野' : '放大取景' }}</button>
        <p v-if="!cameraReady" class="scan-camera-placeholder" role="status">{{ error || detectionHint }}</p>
      </div>
      <template v-if="stage === 'camera'">
        <div v-if="settingsOpen" class="scan-options">
          <el-checkbox v-model="automatic" :disabled="busy">纸张稳定时自动拍摄</el-checkbox>
          <el-checkbox v-model="enhance" :disabled="busy">减轻底色和阴影</el-checkbox>
          <button v-if="cameraReady && !heldGuide" type="button" class="scan-text-button" :disabled="busy"
            @click="lockLiveGuide(); settingsOpen = false">手动调整边框</button>
          <button type="button" class="scan-text-button" :disabled="busy" @click="picker?.click()">用系统相机拍照</button>
        </div>
        <div v-if="cameraReady" class="scan-live-status">
          <span role="status">{{ busy ? '正在校正并检查…' : error || detectionHint }}</span>
          <button v-if="heldGuide" type="button" class="scan-text-button" :disabled="busy" @click="resetLiveGuide">恢复自动找边</button>
          <button v-else-if="waitingForNextPage && pages.length && automatic" type="button" class="scan-text-button"
            :disabled="busy" @click="resumeNextPage('confirmed')">扫描下一页</button>
        </div>
        <div class="scan-controls">
          <button type="button" class="scan-text-button scan-import" :disabled="busy" @click="gallery?.click()">
            <el-icon><Picture /></el-icon><span>相册</span>
          </button>
          <button type="button" class="scan-shutter" :disabled="busy"
            :aria-label="cameraReady ? '拍摄' : '用系统相机拍照'"
            @click="cameraReady ? takePhoto() : picker?.click()"><el-icon><Camera /></el-icon></button>
          <button v-if="pages.length" type="button" class="scan-text-button scan-done" :disabled="busy"
            :aria-label="`查看已扫 ${pages.length} 页`" @click="showBatch">
            <img :src="pages[pages.length - 1]?.url" alt="" /><span>完成 · {{ pages.length }} 页</span>
          </button>
          <button v-else-if="secureCameraPage && !cameraReady && error" type="button" class="scan-text-button"
            :disabled="busy" @click="startCamera"><el-icon><RefreshLeft /></el-icon><span>重试</span></button>
          <span v-else aria-hidden="true"></span>
        </div>
      </template>
      <template v-else-if="stage === 'trim'">
        <p>{{ detectionHint }}</p>
        <div ref="editor" class="scan-editor">
          <img :src="sourceUrl" alt="待裁边的照片" draggable="false" />
          <div class="paper-guide" :style="{ clipPath: polygon(corners) }" />
          <button v-for="(point, index) in corners" :key="index" type="button" class="corner"
            :aria-label="`调整第 ${index + 1} 个纸角`" :style="{ left: point.x * 100 + '%', top: point.y * 100 + '%' }"
            @pointerdown="($event.currentTarget as HTMLElement).setPointerCapture($event.pointerId)"
            @pointermove="moveCorner(index, $event)" @keydown="nudgeCorner(index, $event)" />
        </div>
        <div class="scanner-actions">
          <el-button :disabled="busy" @click="retake">重拍</el-button>
          <el-button type="primary" :loading="busy" :disabled="!sourceUrl" @click="preview">校正并检查</el-button>
        </div>
      </template>
      <template v-else-if="stage === 'preview'">
        <img class="scan-result" :src="resultUrl" alt="裁边及透视校正后的扫描件" />
        <ul v-if="warnings.length" class="scan-warnings" role="alert">
          <li v-for="warning in warnings" :key="warning">{{ warning }}</li>
        </ul>
        <p v-else role="status">扫描件已通过本地检查。确认边缘、题干与答案都完整后加入列表。</p>
        <div class="scanner-actions">
          <el-button v-if="!cameraReady" :disabled="busy" @click="stage = 'trim'">调整边框</el-button>
          <el-button :disabled="busy" @click="turnPage()">旋转 90°</el-button>
          <el-button @click="retake">重拍</el-button>
          <el-button type="primary" :disabled="!canKeep" @click="keepScan">收录本页</el-button>
        </div>
      </template>
      <template v-else>
        <p role="status">已收录 {{ pages.length }} 页。请确认题干和作答完整，页面顺序与试卷一致。</p>
        <ol class="scanned-pages">
          <li v-for="(page, index) in pages" :key="page.url">
            <el-image :src="page.url" :alt="`扫描件第 ${index + 1} 页`" :preview-src-list="pages.map(item => item.url)"
              :initial-index="index" preview-teleported />
            <span>第 {{ index + 1 }} 页</span>
            <el-button link :disabled="busy" :aria-label="`旋转第 ${index + 1} 页`" @click="turnPage(index)">旋转</el-button>
            <el-button link type="danger" :disabled="busy" :aria-label="`删除第 ${index + 1} 页`" @click="removePage(index)">删除</el-button>
          </li>
        </ol>
        <div class="scanner-actions">
          <el-button :disabled="busy || pages.length >= pageLimit" @click="startCamera">继续扫描</el-button>
          <el-button type="primary" :disabled="busy || !pages.length || props.capacity <= 0" @click="finishBatch">完成，加入上传列表</el-button>
        </div>
      </template>
      <el-alert v-if="error && stage !== 'camera'" :title="error" type="warning" :closable="false" />
    </div>
  </el-dialog>
</template>

<style scoped>
.scanner { display: grid; gap: 12px; }
.scanner p { margin: 0; }
.camera-frame, .scan-editor { position: relative; margin: auto; max-width: 100%; }
.camera-frame { overflow: hidden; border-radius: 12px; background: #101b16; }
.camera-frame video { display: block; width: 100%; height: 100%; }
.scan-editor { width: fit-content; }
.scan-editor img, .scan-result { display: block; width: auto; max-width: 100%; max-height: 50dvh; margin: auto; }
.paper-guide { position: absolute; inset: 0; background: rgb(46 185 115 / 25%); pointer-events: none; }
.corner {
  position: absolute; z-index: 1; width: 30px; height: 30px; transform: translate(-50%, -50%);
  border-radius: 50%; border: 3px solid white; background: #287653; touch-action: none; cursor: grab;
}
.scanner-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.scanner-actions :deep(.el-button) { margin: 0; min-height: 42px; }
.scanner-live { color: #f2fbf4; min-height: min(70dvh, 660px); grid-template-rows: auto minmax(165px, 1fr) auto auto; }
.scan-mode { display: flex; align-items: center; justify-content: space-between; gap: 10px; min-height: 42px; }
.scan-mode-choice { display: inline-flex; border: 1px solid #426351; border-radius: 999px; padding: 3px; }
.scan-mode-choice button, .scan-text-button {
  min-height: 40px; padding: 6px 12px; border: 0; border-radius: 999px; background: transparent;
  color: inherit; cursor: pointer; font: inherit;
}
.scan-mode-choice button[aria-pressed="true"] { background: #b5ebc8; color: #0d2d20; font-weight: 700; }
.scan-viewport { background: #0a1310; border: 1px solid #263e31; border-radius: 14px;
  min-height: 0; container-type: size; display: grid; place-items: center; overflow: hidden; position: relative; }
/* 尽量铺开原始画面，保持完整视野，避免竖屏把横向摄像头画面的两侧裁掉。 */
.scan-viewport .camera-frame {
  width: min(100cqw, calc(100cqh * var(--camera-ratio, 1)));
  aspect-ratio: var(--camera-ratio, 1);
}
.camera-frame video { object-fit: contain; }
/* 放大取景和保存共用居中裁切，确保实时边框与扫描件的坐标一致。 */
.scan-viewport-fill .camera-frame { width: 100%; height: 100%; aspect-ratio: auto; border-radius: 0; }
.scan-viewport-fill .camera-frame video { object-fit: cover; }
.scan-preview-size {
  position: absolute; z-index: 2; right: 8px; bottom: 8px;
  background: rgb(10 19 16 / 82%); font-size: 13px;
}
.live-corner { width: 28px; height: 28px; background: #244b39; border-color: #c7f9d9; }
.camera-overlay { position: absolute; width: 100%; height: 100%; inset: 0; pointer-events: none; }
.scan-camera-placeholder { text-align: center; max-width: 28ch; padding: 16px; color: #c1d6c7; }
.scan-options { display: flex; flex-wrap: wrap; gap: 4px 10px; padding: 4px 10px; border-radius: 10px; background: #294336; }
.scan-options :deep(.el-checkbox) { color: #fff; margin-right: 0; }
.scan-options :deep(.el-checkbox__input.is-checked + .el-checkbox__label) { color: #b5ebc8; }
.scan-live-status { color: #c1d6c7; text-align: center; min-height: 2.8em; font-size: 13px; }
.scan-mode .scan-mode-choice, .scan-mode > button { flex-shrink: 0; white-space: nowrap; }
@media (max-width: 420px) {
  .scan-mode { gap: 4px; }
  .scan-mode .scan-mode-choice button, .scan-mode > button { padding-inline: 6px; font-size: 13px; }
}
.scan-controls { display: grid; grid-template-columns: repeat(3, 1fr); align-items: center; justify-items: center; }
.scan-controls .scan-text-button { display: grid; justify-items: center; gap: 4px; padding: 4px; font-size: 13px; }
.scan-controls .scan-text-button .el-icon { font-size: 22px; }
.scan-shutter { width: 68px; height: 68px; border-radius: 50%; border: 2px solid #b5ebc8;
  background: #b5ebc8; box-shadow: inset 0 0 0 5px #17352a; color: #17352a; font-size: 28px; cursor: pointer; }
.scan-shutter:disabled, .scan-text-button:disabled { opacity: .55; }
.scan-done img { width: 34px; height: 42px; object-fit: contain; border: 1px solid #5b8770; border-radius: 4px; }

.scanned-pages { display: grid; grid-template-columns: repeat(auto-fill, minmax(105px, 1fr)); padding: 0; gap: 12px; list-style: none; }
.scanned-pages li { display: grid; gap: 6px; text-align: center; }
.scanned-pages :deep(.el-image) { height: 116px; cursor: zoom-in; }
.scanned-pages :deep(.el-image__inner) { object-fit: contain; }
.scan-warnings { padding-inline-start: 20px; color: var(--el-color-warning-dark-2); }
</style>
