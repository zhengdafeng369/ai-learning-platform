import { cameraEnvironmentError, cameraErrorMessage, startCamera, stopCamera } from './camera'
import { buildScanMetadata, warpToA4Detailed } from './capture'
import { createScannerConfig, DEFAULT_GUIDE_RECT } from './config'
import { detectQuad, loadOpenCv } from './detect'
import { drawOverlay } from './overlay'
import { createStabilityTracker, guideRectToQuad, passesArea, passesGuide } from './stability'
import type { Quad, ScanMetadata, ScannerConfig, ScannerStage } from './types'

export interface CaptureOutcome {
  /** 矫正后的 JPEG；矫正失败时为原始帧。 */
  blob: Blob
  meta: ScanMetadata
  /** 是否成功透视矫正。 */
  warped: boolean
  /** 输出图片实际宽高。 */
  width: number
  height: number
  /** 回退或提示文案。 */
  message?: string
}

export interface ScannerCallbacks {
  /** 阶段与状态文案变化，供页面展示。 */
  onStage?: (stage: ScannerStage, message: string) => void
  /** 捕获并处理完成，进入预览确认。 */
  onCapture?: (outcome: CaptureOutcome) => void
  /** 错误提示。 */
  onError?: (message: string) => void
}

/** 归一化坐标系下画面对角线长度，用于换算四角偏移阈值。 */
const NORMALIZED_DIAGONAL = Math.hypot(1, 1)

/**
 * 前端试卷自动扫描主类：管理 OpenCV 初始化、摄像头、降频检测循环、高亮、稳定判定与自动/手动捕获。
 * 生命周期：init → start(video, overlay) → 循环检测/捕获 → stop；页面卸载时必须调用 stop 释放摄像头与定时器。
 */
export class DocumentScanner {
  private config: ScannerConfig
  private readonly callbacks: ScannerCallbacks
  private cvReady = false
  private stream: MediaStream | null = null
  private video: HTMLVideoElement | null = null
  private overlay: HTMLCanvasElement | null = null
  private sampleCanvas: HTMLCanvasElement | null = null
  private timer: number | undefined
  private running = false
  private busy = false
  private startedAt = 0
  private tracker = createStabilityTracker(createScannerConfig(), DEFAULT_GUIDE_RECT)
  private lastQuad: Quad | null = null
  private lastStableFrames = 0

  constructor(config: Partial<ScannerConfig> = {}, callbacks: ScannerCallbacks = {}) {
    this.config = createScannerConfig(config)
    this.callbacks = callbacks
    this.tracker = createStabilityTracker(this.config, DEFAULT_GUIDE_RECT)
  }

  /** 读取当前配置（副本）。 */
  getConfig(): ScannerConfig {
    return { ...this.config }
  }

  /** 更新配置；检测循环会在下一帧生效。 */
  updateConfig(overrides: Partial<ScannerConfig>) {
    this.config = createScannerConfig({ ...this.config, ...overrides })
    this.tracker = createStabilityTracker(this.config, DEFAULT_GUIDE_RECT)
  }

  /** 异步加载 OpenCV.js；失败时抛出错误，由页面提示并保留手动上传兜底。 */
  async init(): Promise<void> {
    if (this.cvReady) return
    this.emit('loading', '正在加载扫描组件…')
    try {
      await loadOpenCv()
      this.cvReady = true
      this.emit('idle', '扫描组件已就绪')
    } catch (error) {
      const message = error instanceof Error ? error.message : 'OpenCV.js 加载失败'
      this.emit('error', `${message}，请刷新重试或改用手动上传。`)
      throw error
    }
  }

  /** 打开摄像头并开始检测循环。 */
  async start(video: HTMLVideoElement, overlay?: HTMLCanvasElement): Promise<void> {
    const environmentError = cameraEnvironmentError()
    if (environmentError) {
      this.emit('error', environmentError)
      this.callbacks.onError?.(environmentError)
      throw new Error(environmentError)
    }
    if (!this.cvReady) await this.init()
    this.stop()
    this.video = video
    this.overlay = overlay ?? null
    this.emit('camera', '正在打开摄像头…')
    try {
      this.stream = await startCamera(video)
    } catch (error) {
      const message = cameraErrorMessage(error)
      this.emit('error', message)
      this.callbacks.onError?.(message)
      throw error
    }
    this.running = true
    this.startedAt = performance.now()
    this.tracker.reset()
    this.lastQuad = null
    this.lastStableFrames = 0
    this.drawOverlayTo(null)
    this.emit('searching', '请将试卷放入框内')
    this.schedule()
  }

  /** 停止检测循环、关闭摄像头并清空叠加层。 */
  stop() {
    this.running = false
    this.busy = false
    if (this.timer !== undefined) {
      window.clearTimeout(this.timer)
      this.timer = undefined
    }
    stopCamera(this.stream, this.video)
    this.stream = null
    this.video = null
    this.overlay = null
    this.tracker.reset()
    this.lastQuad = null
    this.lastStableFrames = 0
    if (this.sampleCanvas) {
      this.sampleCanvas.width = this.sampleCanvas.height = 0
      this.sampleCanvas = null
    }
    this.emit('idle', '点击开始扫描')
  }

  /** 开关自动捕获；关闭后仍可手动捕获。 */
  setAutoCapture(enabled: boolean) {
    this.config = { ...this.config, autoCapture: enabled }
    this.tracker = createStabilityTracker(this.config, DEFAULT_GUIDE_RECT)
  }

  /** 手动捕获：不依赖稳定状态；未检测到有效四角时使用引导框区域兜底。 */
  async captureManual(): Promise<void> {
    if (this.busy || !this.video || !this.video.videoWidth) return
    const quad = this.lastQuad && passesArea(this.lastQuad, this.config)
      && passesGuide(this.lastQuad, DEFAULT_GUIDE_RECT, this.config.guideToleranceRatio)
      ? this.lastQuad
      : guideRectToQuad(DEFAULT_GUIDE_RECT)
    await this.capture(quad, false, this.lastStableFrames)
  }

  private emit(stage: ScannerStage, message: string) {
    this.callbacks.onStage?.(stage, message)
  }

  private schedule() {
    if (!this.running || this.busy) return
    this.timer = window.setTimeout(() => { void this.detectOnce() }, this.config.detectIntervalMs)
  }

  private async detectOnce(): Promise<void> {
    this.timer = undefined
    if (!this.running || this.busy) return
    const video = this.video
    if (!video || !video.videoWidth || video.readyState < 2) {
      this.schedule()
      return
    }
    let quad: Quad | null = null
    try {
      // 高分辨率流（如 4K）下限制采样长边，避免每帧检测过慢；1080p 仍按配置的 0.4 降采样。
      const scale = Math.max(0.1, Math.min(1, this.config.downsampleScale, 960 / Math.max(video.videoWidth, video.videoHeight)))
      const width = Math.max(1, Math.round(video.videoWidth * scale))
      const height = Math.max(1, Math.round(video.videoHeight * scale))
      if (!this.sampleCanvas) this.sampleCanvas = document.createElement('canvas')
      const sample = this.sampleCanvas
      if (sample.width !== width || sample.height !== height) {
        sample.width = width
        sample.height = height
      }
      sample.getContext('2d')!.drawImage(video, 0, 0, width, height)
      quad = detectQuad(sample, this.config)
    } catch (error) {
      const message = error instanceof Error ? error.message : '试卷检测失败'
      this.running = false
      this.emit('error', message)
      this.callbacks.onError?.(message)
      return
    }
    this.lastQuad = quad
    this.drawOverlayTo(quad)
    const now = performance.now()
    const decision = this.tracker.observe(quad, NORMALIZED_DIAGONAL, now)
    this.lastStableFrames = decision.count
    if (!quad) {
      this.emit('searching', '请将试卷放入框内')
    } else if (!passesArea(quad, this.config)
      || !passesGuide(quad, DEFAULT_GUIDE_RECT, this.config.guideToleranceRatio)) {
      this.emit('detecting', '请将试卷完整放入框内')
    } else if (decision.count > 0) {
      this.emit('stable', `已稳定，保持不动 · ${Math.min(decision.count, this.config.stableFrames)}/${this.config.stableFrames}`)
    } else {
      this.emit('detecting', '检测到试卷，请保持稳定')
    }
    // 摄像头刚打开时对焦和曝光尚未稳定，先等待一小段时间再允许自动抓拍，避免拍到模糊画面。
    const warmedUp = now - this.startedAt >= 1200
    if (decision.ready && quad && !this.busy && warmedUp) {
      this.tracker.markCaptured(now)
      await this.capture(quad, true, decision.count)
      // capture 的 finally 已重新排程，这里只需清零稳定计数，避免重复定时器。
      if (this.running) this.tracker.reset()
      return
    }
    if (decision.ready && quad && !this.busy && !warmedUp) {
      this.emit('detecting', '正在对焦，请保持稳定')
    }
    this.schedule()
  }

  private async capture(quad: Quad, autoCaptured: boolean, stabilityFrames: number): Promise<void> {
    const video = this.video
    if (!video || this.busy) return
    this.busy = true
    if (this.timer !== undefined) {
      window.clearTimeout(this.timer)
      this.timer = undefined
    }
    this.emit('capturing', '已捕获，正在处理…')
    try {
      const outcome = await warpToA4Detailed(video, quad, this.config)
      const meta = buildScanMetadata({
        quad,
        autoCaptured,
        stabilityFrames,
        guidePass: passesGuide(quad, DEFAULT_GUIDE_RECT, this.config.guideToleranceRatio),
        imageWidth: outcome.width,
        imageHeight: outcome.height,
      })
      this.emit('preview', outcome.message ?? '请确认扫描结果')
      this.callbacks.onCapture?.({ ...outcome, meta })
    } catch (error) {
      const message = error instanceof Error ? error.message : '扫描处理失败，请重拍'
      this.emit('error', message)
      this.callbacks.onError?.(message)
    } finally {
      this.busy = false
      if (this.running) this.schedule()
    }
  }

  private drawOverlayTo(quad: Quad | null) {
    const canvas = this.overlay
    if (!canvas) return
    const width = canvas.clientWidth || canvas.width
    const height = canvas.clientHeight || canvas.height
    if (!width || !height) return
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width
      canvas.height = height
    }
    const ctx = canvas.getContext('2d')
    if (ctx) drawOverlay(ctx, quad, width, height, DEFAULT_GUIDE_RECT)
  }
}
