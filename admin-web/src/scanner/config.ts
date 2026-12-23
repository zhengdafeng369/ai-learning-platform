import type { GuideRect, ScannerConfig } from './types'

/** 扫描器默认配置，与开发文档 6.2 保持一致。 */
export const DEFAULT_CONFIG: ScannerConfig = {
  detectIntervalMs: 120,
  downsampleScale: 0.4,
  stableFrames: 5,
  maxCornerDiffRatio: 0.03,
  minAreaRatio: 0.25,
  maxAreaRatio: 0.95,
  guideToleranceRatio: 0.08,
  cooldownMs: 1500,
  targetWidth: 1200,
  targetHeight: 1700,
  autoCapture: true,
  autoUpload: false,
}

/** 居中引导框（归一化坐标），提示用户把试卷放入框内。 */
export const DEFAULT_GUIDE_RECT: GuideRect = { x: 0.08, y: 0.05, w: 0.84, h: 0.9 }

/** 合并用户配置与默认配置，返回新对象，避免修改 DEFAULT_CONFIG。 */
export function createScannerConfig(overrides: Partial<ScannerConfig> = {}): ScannerConfig {
  return { ...DEFAULT_CONFIG, ...overrides }
}
