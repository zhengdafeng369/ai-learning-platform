/**
 * 前端试卷自动扫描模块的公共类型定义。
 *
 * 坐标约定：Quad 的四个点与 GuideRect 均使用 0~1 归一化坐标（相对原始视频帧或预览画布），
 * 这样检测（降采样帧）、高亮（overlay 画布）与矫正（全分辨率帧）之间只需按尺寸缩放，不会串坐标。
 */

/** 归一化平面坐标点。 */
export type Point = { x: number; y: number }

/** 试卷四角，顺序固定为：左上、右上、右下、左下。 */
export type Quad = [Point, Point, Point, Point]

/** 引导框（归一化坐标，x/y 为左上角，w/h 为宽高）。 */
export interface GuideRect {
  x: number
  y: number
  w: number
  h: number
}

/** 扫描器可调配置。 */
export interface ScannerConfig {
  /** 检测间隔（毫秒），默认 120。 */
  detectIntervalMs: number
  /** 检测降采样比例，默认 0.4。 */
  downsampleScale: number
  /** 连续稳定帧数阈值，默认 5。 */
  stableFrames: number
  /** 相邻帧四角最大偏移 / 画面对角线，默认 0.03。 */
  maxCornerDiffRatio: number
  /** 试卷面积占画面比例下限，默认 0.25。 */
  minAreaRatio: number
  /** 试卷面积占画面比例上限，默认 0.95。 */
  maxAreaRatio: number
  /** 四角允许超出引导框的比例，默认 0.08。 */
  guideToleranceRatio: number
  /** 自动捕获冷却时间（毫秒），默认 1500。 */
  cooldownMs: number
  /** 矫正输出宽度，默认 1200。 */
  targetWidth: number
  /** 矫正输出高度，默认 1700（A4 比例）。 */
  targetHeight: number
  /** 是否开启自动捕获，默认 true。 */
  autoCapture: boolean
  /** 捕获后是否自动上传，默认 false（先预览确认）。 */
  autoUpload: boolean
}

/** 扫描件元数据，随上传表单的 meta 字段提交。 */
export interface ScanMetadata {
  source: 'frontend_scanner'
  autoCaptured: boolean
  quad: Quad
  stabilityFrames: number
  guidePass: boolean
  imageWidth: number
  imageHeight: number
  timestamp: number
  appVersion: string
}

/** 扫描流程阶段。 */
export type ScannerStage =
  | 'idle'
  | 'loading'
  | 'camera'
  | 'searching'
  | 'detecting'
  | 'stable'
  | 'capturing'
  | 'processing'
  | 'preview'
  | 'uploading'
  | 'success'
  | 'error'
