/**
 * 模板扫描弹窗的组合式函数模块。
 *
 * 职责：相机取景、自动找边（区域轮廓 / 直线纸边 / 字迹框三级回退）、透视矫正与光照增强、
 * 多页连续收录与结果确认。
 * 依赖：浏览器 mediaDevices 与 Canvas；图像算法来自同目录的 inkBounds / paperEdges /
 * paperGeometry / scanImage，本模块不发起 HTTP 请求，扫描结果经 emit('scanned') 交给页面去上传。
 * 生命周期：在 onBeforeUnmount 中调用 closeScanner，停止相机、清空定时器并撤销全部 ObjectURL；
 * 若在弹窗内提前返回上一页，也应手动调用 closeScanner，否则相机与预览流会继续占用。
 */
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { detectInkBounds } from './inkBounds'
import { detectPaperEdges } from './paperEdges'
import { createPaperStability, defaultCorners, detectPaper, distance, validPaper, visibleCameraCrop, type Corners } from './paperGeometry'
import { captureCanvas, cleanPaperLighting, jpegFile, scannedPageWarnings, straightenPaper, rotateScan } from './scanImage'
import { withTimeout } from './withTimeout'

/** 打开相机（getUserMedia + 首帧播放）的兜底超时，避免个别机型长期停在「正在打开…」。 */
const CAMERA_OPEN_TIMEOUT_MS = 8000

/**
 * 扫描过程诊断采样：键是指标名，值是可直接序列化的读数。
 * 常见键：stage（阶段标记）、detected（是否检测到边界）、contrast（明暗对比）、stable（稳定帧数）、
 * camera / focus（镜头与对焦能力）、width / height（取景尺寸）、top（检出边界的前两个角点坐标）。
 */
export type ScannerDiagnostic = Record<string, string | number | boolean>

/**
 * 扫描器向上层抛出的事件签名。
 * 具名函数类型而非对象形式，是为了让 emit 同时支持 scanned 与 diagnostic 两种重载。
 */
interface ScannerEmit {
  /** 单页确认收录时抛出最终扫描图，调用方负责上传或转存。 */
  (event: 'scanned', file: File): void
  /** 取景、找边、拍摄各阶段上报一条诊断采样，仅用于排障与埋点。 */
  (event: 'diagnostic', sample: ScannerDiagnostic): void
}

/**
 * 相机取景、自动找边、扫描流水线与多页收录状态机；副作用在卸载时统一清理。
 * @param props capacity 为本次最多可收录的页数，同时决定默认是否连续扫描；
 *   disabled 由页面用于禁用扫码入口，本函数内部不读取。
 * @param emit scanned 在确认收录时按顺序逐页抛出；diagnostic 上报各阶段诊断采样。
 * @returns 模板所需的全部状态与操作方法，成员含义见下方逐个声明处的注释。
 * @example const scanner = useDocumentScanner({ capacity: 5 }, (event, payload) => handle(event, payload))
 */
export function useDocumentScanner(props: { disabled?: boolean; capacity: number }, emit: ScannerEmit) {
  let lastDiagnostic = 0
  let usingInkBounds = false
  let focusCapability = 'unavailable'
  function diagnostic(sample: Record<string, string | number | boolean>) {
    emit('diagnostic', sample)
  }
  /** 扫描弹层是否可见。 */
  const open = ref(false)
  /** 相机预览用的 video 元素，由模板 ref 注入。 */
  const video = ref<HTMLVideoElement>()
  /** 隐藏的拍照选择框（部分浏览器可直接调起原生相机）。 */
  const picker = ref<HTMLInputElement>()
  /** 隐藏的相册选择框，用于从已有照片裁边校正。 */
  const gallery = ref<HTMLInputElement>()
  /** 四角编辑容器，拖动时用它换算指针位置到 0~1 比例。 */
  const editor = ref<HTMLElement>()
  /** 流程阶段：camera 取景 → trim 校正四角 → preview 结果预览 → review 多页确认。 */
  const stage = ref<'camera' | 'trim' | 'preview' | 'review'>('camera')
  /** 相机画面是否已开始播放，未就绪时不显示快门与取景框。 */
  const cameraReady = ref(false)
  /** 取景设置面板（自动快门、连续扫描、光照增强等）是否展开。 */
  const settingsOpen = ref(false)
  /** 找边目标：整页，或摊开练习册的左 / 右半页。 */
  const pageTarget = ref<'whole' | 'left' | 'right'>('whole')
  /** 拍摄、矫正或请求进行中；为真时禁用快门与四角编辑。 */
  const busy = ref(false)
  /** 稳定帧达标后是否自动按快门。 */
  const automatic = ref(true)
  /** 相机画面的宽高比，用于让取景框与视频等比对齐。 */
  const cameraRatio = ref(1)
  /** 预览图是否铺满容器（否则按原始比例显示）。 */
  const fillPreview = ref(true)
  /** 是否连续收录多页；页数为 1 时会被 openScanner 自动关掉。 */
  const continuous = ref(true)
  /** 是否对矫正后的图做光照增强（去阴影）。 */
  const enhance = ref(true)
  /** 已收录的页面及其预览 ObjectURL，确认时按顺序交给上层。 */
  const pages = ref<{ file: File; url: string }[]>([])
  /** 本次最多收录页数，由 props.capacity 初始化。 */
  const pageLimit = ref(1)
  /** 已收录一页、等待用户翻页的状态；为真时暂停自动快门并提示翻页。 */
  const waitingForNextPage = ref(false)
  let paperAbsentSince: number | null = null
  let lastTrackingDiagnostic = 0
  const corners = ref<Corners>(defaultCorners())
  /** 自动检测出的纸边；相邻帧之间做平滑，画面里没有纸时为 null。 */
  const guide = ref<Corners | null>(null)
  /** 相机取景阶段的四角编辑容器（点击锁定后编辑用）。 */
  const liveEditor = ref<HTMLElement>()
  /** 用户锁定后的四角；锁定期内不再跟随检测结果，避免手抖导致框跳动。 */
  const heldGuide = ref<Corners | null>(null)
  /** 取景层实际展示的四角：锁定值优先，否则用最近一次检测结果。 */
  const liveGuide = computed(() => heldGuide.value ?? guide.value)
  /** 取景提示文案（对准、保持稳定、翻页等引导语）。 */
  const detectionHint = ref('')
  /** 面向用户的错误信息，非空时在弹层内展示。 */
  const error = ref('')
  /** 矫正后的结果图 ObjectURL，清空时负责撤销。 */
  const resultUrl = ref('')
  /** 矫正前的原图 ObjectURL，用于让用户对照裁边。 */
  const sourceUrl = ref('')
  /** 扫描质量提示（过暗、边缘被裁等），非空时不允许直接收录。 */
  const warnings = ref<string[]>([])
  let original: HTMLCanvasElement | undefined
  let result: File | undefined
  let stream: MediaStream | undefined
  let timer: number | undefined
  let generation = 0
  const stability = createPaperStability()

  /** 把四角换算成 CSS clip-path 多边形，模板据此裁出取景框。 */
  const polygon = (points: Corners) => `polygon(${points.map(p => `${p.x * 100}% ${p.y * 100}%`).join(',')})`
  /** 当前页面是否满足相机的安全上下文要求（HTTPS 或本机地址），不满足时只能走选图路径。 */
  const secureCameraPage = window.isSecureContext && (location.protocol === 'https:'
    || ['localhost', '127.0.0.1', '[::1]'].includes(location.hostname))
  /** 当前结果是否可直接收录：处在预览阶段、有结果图、无质量提示且不在处理中。 */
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

  /**
   * 关闭扫描器并释放资源：停止相机、撤销图片 ObjectURL、清空已收录页。
   * 副作用：递增 generation，让所有在途的异步结果自行作废；同时重置翻页等待状态。
   */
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

  /**
   * 切换找边目标（整页 / 左半页 / 右半页）。
   * 处理中不响应；切换后清空取景框、重置稳定度，并取消「等待翻页」状态。
   */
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

  /**
   * 视频尺寸变化后更新宽高比；比例变化时丢弃旧的取景框并重新找边。
   * @param element 当前 video 元素，尺寸为 0 时直接返回。
   */
  function updateCameraRatio(element: HTMLVideoElement) {
    if (!element.videoWidth || !element.videoHeight) return
    const ratio = element.videoWidth / element.videoHeight
    if (Math.abs(cameraRatio.value - ratio) < .0001) return
    cameraRatio.value = ratio
    guide.value = null
    resetLiveGuide()
  }

  /** 固定当前取景框，之后拖动四角不再被自动检测结果覆盖。 */
  function lockLiveGuide() {
    if (!heldGuide.value) heldGuide.value = (guide.value ?? targetCrop()).map(point => ({ ...point })) as Corners
  }

  /** 解除固定并清零稳定度，重新开始自动找边。 */
  function resetLiveGuide() {
    heldGuide.value = null
    stability.reset()
  }

  /** 切换预览图铺满 / 原比例显示；两种模式的取景区域不同，需重新找边。 */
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

  /**
   * 打开扫描器：按 capacity 决定页数上限与是否连续扫描，并立即进入相机阶段。
   * 副作用：打开前先让当前焦点失焦，避免移动端键盘遮挡取景。
   */
  function openScanner() {
    if (document.activeElement instanceof HTMLElement) document.activeElement.blur()
    pageTarget.value = 'whole'
    pageLimit.value = Math.max(1, props.capacity)
    continuous.value = pageLimit.value > 1
    void startCamera()
  }

  /**
   * 申请后置摄像头、启动预览并开始每 280ms 的找边轮询。
   * 副作用：占用摄像头并启动定时器；非 HTTPS、浏览器不支持或权限被拒时只写入 error 与提示，不抛异常。
   * 并发保护：进入时递增 generation 作为令牌，await 之后令牌不一致说明已被关闭或重新打开，需丢弃结果并停止新流。
   */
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
      // 部分机型/权限弹窗未响应时 getUserMedia 会一直挂起，超时后按「相机启动失败」兜底。
      const device = await withTimeout(
        navigator.mediaDevices.getUserMedia({
          video: { facingMode: { ideal: 'environment' }, width: { ideal: 2160 }, height: { ideal: 2880 } },
          audio: false,
        }),
        CAMERA_OPEN_TIMEOUT_MS,
        'CameraTimeout',
        late => late.getTracks().forEach(track => track.stop()),
      )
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
      await withTimeout(element.play(), CAMERA_OPEN_TIMEOUT_MS, 'CameraTimeout')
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
        CameraTimeout: '相机启动超时。可能是系统相机被其他应用占用，或权限弹窗没有响应。请点重试，或先拍照再裁边和校正。',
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

  /**
   * 拍摄当前取景区域并进入矫正流水线。
   * @param autoCapture 为真表示自动快门：没有有效取景框时不拍，字迹框结果也只进预览不自动收录。
   * 副作用：写 busy / error，并在满足条件时直接收录为下一页。
   */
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

  /**
   * 读取用户选择的本地照片：限制 20 MB，在整图上找边后进入四角校正。
   * @param event 图片输入框的 change 事件，读取后立即清空 value 以便重复选同一张。
   * 副作用：停止相机、递增 generation 作废旧会话，并在读取期间置 busy。
   */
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

  /**
   * 拖动第 index 个角点：相机阶段先把取景框锁定再编辑，结果按容器宽高裁剪到 0~1。
   * 需要指针已捕获，否则拖动可能来自误触。
   */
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

  /**
   * 用方向键微调第 index 个角点，每次 1%，用于触屏难以精细拖动的场景。
   * 只处理方向键，其他按键不拦截。
   */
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

  /** 按当前四角矫正原图并生成预览；四角交叉或范围过小时只提示，不进入处理。 */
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

  /**
   * 收录当前预览结果为新的一页；页数达到上限或未开启连续扫描时转入多页确认。
   * 副作用：清空当前预览、重置取景框，并重新开始等待翻页。
   */
  function keepScan() {
    if (canKeep.value && result) collectPage(result)
  }

  /** 停止相机并进入多页确认阶段，清空当前单页的预览结果。 */
  function showBatch() {
    stopCamera()
    clearImages()
    stage.value = 'review'
  }

  /**
   * 重拍：相机仍在播放时直接回到取景，否则重新申请相机。
   * 副作用：清空当前结果与取景框，并置为等待翻页状态。
   */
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

  /**
   * 删除指定页并撤销其预览 ObjectURL。
   * @param index 页在 pages 中的下标，越界时静默忽略。
   */
  function removePage(index: number) {
    const [removed] = pages.value.splice(index, 1)
    if (removed) URL.revokeObjectURL(removed.url)
  }

  /**
   * 旋转图片 90°，用于纠正横放的试卷。
   * @param index 省略时旋转当前预览结果，传入时旋转对应页。
   * 副作用：替换 File 并重建 ObjectURL（旧 URL 会先撤销）。
   */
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

  /**
   * 确认收录：按 capacity 截断后逐页 emit('scanned')，随后关闭扫描器。
   * 副作用：触发上层上传回调并清空全部本地状态。
   */
  function finishBatch() {
    const confirmed = pages.value.slice(0, props.capacity).map(page => page.file)
    if (!confirmed.length || busy.value) return
    confirmed.forEach(file => emit('scanned', file))
    closeScanner()
  }

  return {
    open,
    video,
    picker,
    gallery,
    editor,
    liveEditor,
    stage,
    cameraReady,
    settingsOpen,
    pageTarget,
    busy,
    automatic,
    cameraRatio,
    fillPreview,
    continuous,
    enhance,
    pages,
    pageLimit,
    waitingForNextPage,
    corners,
    heldGuide,
    liveGuide,
    detectionHint,
    error,
    resultUrl,
    sourceUrl,
    warnings,
    polygon,
    secureCameraPage,
    canKeep,
    closeScanner,
    selectPageTarget,
    updateCameraRatio,
    lockLiveGuide,
    resetLiveGuide,
    togglePreviewSize,
    resumeNextPage,
    openScanner,
    startCamera,
    takePhoto,
    loadPhoto,
    moveCorner,
    nudgeCorner,
    preview,
    keepScan,
    showBatch,
    retake,
    removePage,
    turnPage,
    finishBatch,
  }
}
