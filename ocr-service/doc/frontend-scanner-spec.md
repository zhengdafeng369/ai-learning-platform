
---

# 前端试卷自动扫描模块开发文档

版本：v1.0  
适用范围：前端摄像头采集层  
目标：实现“打开摄像头自动定位试卷 → 实时高亮 → 稳定后自动抓拍 → 透视矫正 → 交给现有上传接口”的夸克式扫描体验。

---

## 1. 背景与现状

现有链路已跑通：

```
拍照上传 → 火山 API 切题 → DeepSeek 分析对错/知识点/错因 → 入库错题集 → 本地学情分析 → 生成报告
```

本地切题 Agent 使用 Qwen2.5-VL + PaddleOCR-VL。当前问题：

1. 前端直接调用摄像头拍摄，没有实时文档定位和高亮，用户不知道是否拍正、拍全。
2. 手机拍照存在倾斜、透视变形、阴影、试卷出框等问题，影响后续 OCR 和切题。
3. 需要实现类似夸克扫描的体验：打开摄像头即可自动识别试卷边界，稳定后自动抓拍并矫正。

---

## 2. 目标与非目标

### 2.1 目标

- 打开摄像头后实时检测试卷四角，叠加高亮轮廓或半透明遮罩。
- 连续多帧四角坐标稳定后自动触发捕获。
- 对当前全分辨率视频帧做透视变换，输出矫正后的矩形试卷图。
- 矫正图直接替换现有“拍照上传”的原始照片，后端切题、OCR、DeepSeek 分析链路不改。
- 保留手动捕获按钮和自动捕获开关，自动捕获失败时可手动兜底。

### 2.2 非目标

- 不做弯曲、褶皱、三维展平。前端只处理平面四边形透视矫正；弯曲场景提示压平，或由后端 PaddleOCR-VL 的 `use_layout_deform=True` 兜底。
- 不替换后端切题 Agent。
- 不修改现有上传接口的核心字段；只新增可选元数据字段。
- 首版不追求复杂背景全自动，优先保证纯色/对比明显桌面场景稳定。

---

## 3. 总体架构

```
摄像头视频流 video（保持 60fps 预览）
        │
        ▼
检测循环（降频 4–8fps，离屏 canvas 降采样到 40%）
        │
        ▼
文档四角检测 detectQuad()
        │
        ▼
叠加层 canvas 绘制高亮轮廓/遮罩
        │
        ▼
稳定性状态机：连续 N 帧四角偏移 < 阈值
        │
        ├─ 不稳定 → 继续检测
        └─ 稳定 → 自动抓拍
                    │
                    ▼
        对当前全分辨率帧做透视矫正
                    │
                    ▼
        输出 JPEG/Blob + 元数据 → 现有上传接口
```

关键原则：**原始视频流畅播放，检测和高亮降频执行；检测用低分辨率，矫正用全分辨率。**

---

## 4. 技术选型

### 4.1 首选方案

- **OpenCV.js**：负责轮廓检测、四边形拟合、透视变换。
- **jscanify**：用于快速实现高亮和 `extractPaper` 透视矫正；如果当前版本不暴露四角坐标，使用 OpenCV 自定义 `detectQuad()` 获取四角，再用 `warpPerspective` 或 jscanify 矫正。
- 前端框架不限，按现有项目技术栈实现；以下示例用 TypeScript。

### 4.2 备选方案

- `eduone-scanner-sdk`：自带自动捕获、稳定性跟踪、Web Worker，适合不想自己维护状态机时替换。
- `t-scanner` / `quannq`：零依赖纯 Canvas 方案，适合 OpenCV.js 体积影响首屏时迁移。

首版建议：**OpenCV.js + 自定义 detectQuad + 自定义稳定状态机 + jscanify 或 OpenCV warpPerspective**。不要同时引入多套扫描库。

### 4.3 依赖加载要求

- OpenCV.js 必须异步加载，加载完成前禁用扫描入口或显示“正在加载扫描组件”。
- 必须等待 `cv` 运行时初始化完成后再调用 OpenCV API。
- 摄像头 API 必须运行在 HTTPS 或 localhost。
- 移动端使用 `facingMode: 'environment'`。

---

## 5. 模块与文件结构

建议新增目录：

```
src/scanner/
  types.ts              # Quad、ScannerConfig、ScanMetadata 等类型
  config.ts             # 默认配置
  camera.ts             # 摄像头初始化、权限、停止
  detect.ts             # OpenCV 文档四角检测
  overlay.ts            # 高亮绘制
  stability.ts          # 稳定状态机
  capture.ts            # 全分辨率帧抓取与透视矫正
  upload.ts             # 上传适配器，兼容现有接口
  DocumentScanner.ts    # 对外主类/组合式函数
  scanner.test.ts       # 单元测试
```

页面组件：

```
ScannerView.vue / ScannerView.tsx
  - video 预览
  - overlay canvas
  - 引导框
  - 状态提示
  - 手动捕获按钮
  - 自动捕获开关
  - 矫正结果预览/重拍
```

---

## 6. 核心数据结构与配置

### 6.1 类型定义

```ts
export type Point = { x: number; y: number };
export type Quad = [Point, Point, Point, Point]; // 左上、右上、右下、左下

export interface ScannerConfig {
  detectIntervalMs: number;      // 检测间隔，默认 120
  downsampleScale: number;       // 检测降采样比例，默认 0.4
  stableFrames: number;          // 连续稳定帧数，默认 5
  maxCornerDiffRatio: number;    // 相邻帧四角最大偏移 / 画面对角线，默认 0.03
  minAreaRatio: number;          // 试卷面积占画面比例下限，默认 0.25
  maxAreaRatio: number;          // 上限，默认 0.95
  guideToleranceRatio: number;   // 四角允许超出引导框的比例，默认 0.08
  cooldownMs: number;            // 自动捕获冷却，默认 1500
  targetWidth: number;           // 输出宽度，默认 1200
  targetHeight: number;          // 输出高度，默认 1700（A4 比例）
  autoCapture: boolean;          // 默认 true
  autoUpload: boolean;           // 首版建议 false，先预览确认；稳定后可 true
}

export interface ScanMetadata {
  source: 'frontend_scanner';
  autoCaptured: boolean;
  quad: Quad;
  stabilityFrames: number;
  guidePass: boolean;
  imageWidth: number;
  imageHeight: number;
  timestamp: number;
  appVersion: string;
}
```

### 6.2 默认配置

```ts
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
};
```

---

## 7. 检测与高亮实现

### 7.1 检测循环

要求：

- 使用 `setTimeout` 或 `requestAnimationFrame` 降频，约 100–150ms 一次。
- 复用离屏 canvas，不要每次创建。
- 将视频帧按 `downsampleScale` 绘制到离屏 canvas。
- 调用 `detectQuad()`，返回四角坐标；检测不到返回 `null`。
- 将四角坐标按比例映射回 overlay canvas 尺寸。
- 在 overlay canvas 上绘制高亮轮廓和半透明遮罩。
- 检测不到时清空 overlay，并重置稳定计数。

### 7.2 detectQuad 实现要求

使用 OpenCV.js 轮廓法，关键步骤：

1. `cv.imread(sourceCanvas)`。
2. 转灰度 `cv.cvtColor`。
3. 高斯模糊 `cv.GaussianBlur`。
4. Canny 边缘检测或自适应阈值。
5. 形态学闭运算连接断边。
6. `cv.findContours` 找外轮廓。
7. 按面积从大到小排序，过滤面积比例不在 `[minAreaRatio, maxAreaRatio]` 的轮廓。
8. `cv.approxPolyDP` 拟合多边形，取 4 个顶点的轮廓。
9. 对四角排序：左上、右上、右下、左下。
10. 释放所有 `cv.Mat`，避免内存泄漏。

函数签名：

```ts
export function detectQuad(sourceCanvas: HTMLCanvasElement, config: ScannerConfig): Quad | null;
```

注意：所有 OpenCV Mat 必须在 `finally` 中释放。

### 7.3 高亮绘制

函数签名：

```ts
export function drawOverlay(
  ctx: CanvasRenderingContext2D,
  quad: Quad | null,
  overlayWidth: number,
  overlayHeight: number,
  guideRect: { x: number; y: number; w: number; h: number }
): void;
```

要求：

- quad 存在时绘制闭合轮廓线，线宽 3–4px，颜色高对比。
- 可绘制半透明遮罩，突出试卷区域。
- quad 为 null 时清空 overlay，并绘制引导框提示。
- 引导框始终显示，提示用户将试卷放入框内。

---

## 8. 稳定性与自动抓拍

### 8.1 稳定性判定

```ts
export function maxCornerDiff(a: Quad, b: Quad): number {
  return Math.max(...a.map((p, i) => Math.hypot(p.x - b[i].x, p.y - b[i].y)));
}
```

要求：

- 偏移阈值 = `maxCornerDiffRatio * 画面对角线长度`。
- 连续 `stableFrames` 帧偏移小于阈值，才认为稳定。
- 检测不到、面积比例不合格、四角超出引导框容差时，稳定计数清零。

### 8.2 引导框约束

- 四角坐标允许超出引导框 `guideToleranceRatio`，超出则拒绝。
- 试卷中心点应在引导框内。
- 面积比例必须在 `[minAreaRatio, maxAreaRatio]`。

### 8.3 自动抓拍状态机

伪代码：

```ts
let stableCount = 0;
let lastQuad: Quad | null = null;
let lastCaptureAt = 0;

function onDetect(quad: Quad | null, frameDiagonal: number) {
  if (!quad || !passGuide(quad) || !passArea(quad)) {
    stableCount = 0;
    lastQuad = null;
    return;
  }

  const threshold = config.maxCornerDiffRatio * frameDiagonal;
  if (lastQuad && maxCornerDiff(quad, lastQuad) < threshold) {
    stableCount++;
  } else {
    stableCount = 0;
  }
  lastQuad = quad;

  if (
    config.autoCapture &&
    stableCount >= config.stableFrames &&
    Date.now() - lastCaptureAt > config.cooldownMs
  ) {
    lastCaptureAt = Date.now();
    captureAndWarpFullResolutionFrame(quad);
  }
}
```

要求：

- 自动捕获触发后暂停检测循环，处理完成再恢复。
- 提供自动捕获开关。
- 提供手动捕获按钮，手动捕获不依赖稳定状态。
- 自动捕获后生成矫正图并进入预览；默认 `autoUpload=false` 时用户确认后上传；联调稳定后可将 `autoUpload` 设为 true 直接上传。
- 自动捕获后给出明确状态提示：“已捕获，正在处理”或“请确认扫描结果”。

---

## 9. 透视矫正与上传

### 9.1 透视矫正

输入：当前全分辨率视频帧、四角坐标。  
输出：矫正后的矩形图像 Blob。

要求：

- 目标尺寸默认 1200×1700，保持 A4 比例；也可按检测四边形比例计算，避免拉伸。
- 使用 `cv.getPerspectiveTransform` + `cv.warpPerspective`，或 jscanify `extractPaper`。
- 输出 JPEG，质量 0.92。
- 矫正后释放所有 Mat。
- 矫正失败时回退到原始帧并提示用户重拍。

函数签名：

```ts
export async function warpToA4(
  video: HTMLVideoElement,
  quad: Quad,
  config: ScannerConfig
): Promise<Blob>;
```

### 9.2 上传适配

保持现有上传接口不变。示例：

```ts
export async function uploadScan(blob: Blob, meta: ScanMetadata) {
  const form = new FormData();
  form.append('image', blob, 'scan.jpg'); // 如现有字段是 file，改为 file
  form.append('meta', JSON.stringify(meta));

  const res = await fetch('/api/upload', {
    method: 'POST',
    body: form,
  });
  if (!res.ok) throw new Error('上传失败');
  return res.json();
}
```

要求：

- 不修改现有接口 URL 和主文件字段名；如字段名不同，在 `upload.ts` 做适配。
- `meta` 作为可选字段附加；后端不支持时忽略，不影响主流程。
- 上传失败时保留矫正图，提供重试。

---

## 10. UI/UX 要求

页面元素：

- 视频预览区域。
- 叠加 canvas，覆盖在视频上。
- 居中引导框，提示“请将试卷放入框内”。
- 状态文案：加载中 / 请放入试卷 / 检测中 / 已稳定 / 已捕获 / 处理中 / 上传成功 / 上传失败。
- 手动捕获按钮。
- 自动捕获开关。
- 矫正结果预览图 + 重拍按钮 + 确认上传按钮（当 `autoUpload=false`）。
- 权限失败、HTTPS 错误、摄像头占用等错误提示。

要求：

- 移动端优先，适配横竖屏。
- 自动捕获触发时给出视觉反馈，避免用户以为卡住。
- 检测不到时不要频繁闪烁，保持引导框和提示。

---

## 11. 异常处理

必须覆盖：

| 场景 | 处理 |
|---|---|
| 非 HTTPS | 提示“摄像头需要 HTTPS 或 localhost 环境” |
| 权限拒绝 | 提示开启摄像头权限，提供重试 |
| 无摄像头/被占用 | 提示并允许手动上传图片兜底 |
| OpenCV.js 加载失败 | 显示错误，禁用扫描，保留手动上传 |
| 检测不到试卷 | 清空高亮，提示“请将试卷放入框内” |
| 自动捕获失败 | 回退手动捕获，提示重拍 |
| 透视矫正失败 | 使用原始帧并提示重拍 |
| 上传失败 | 保留矫正图，提供重试 |

---

## 12. 性能要求

- 视频预览保持流畅，检测循环不低于 4fps。
- 检测使用降采样帧，禁止全分辨率每帧跑 OpenCV。
- 复用离屏 canvas 和 Mat，避免频繁创建。
- OpenCV.js 异步加载，不阻塞首屏。
- P0 可主线程实现；P1 将检测和矫正移入 Web Worker，主线程只负责视频流和绘制。
- 自动捕获触发后暂停检测循环，避免重复触发。

---

## 13. 测试与验收

### 13.1 单元测试

必须覆盖：

- `maxCornerDiff` 计算正确。
- 稳定性状态机：连续稳定帧触发、抖动重置、冷却生效。
- 面积比例过滤和引导框过滤。
- 四角排序正确。
- 元数据生成正确。

### 13.2 手工测试场景

| 场景 | 预期 |
|---|---|
| 纯色桌面，试卷平整，居中 | 实时高亮，稳定后自动捕获，矫正图完整 |
| 木纹桌面，试卷边缘明显 | 能检测；误检桌面时引导框过滤 |
| 手机阴影落在试卷上 | 自适应阈值可检测，失败时提示重拍 |
| 试卷部分出框 | 不自动捕获，提示放入框内 |
| 手抖 | 稳定计数重置，不误触发 |
| 试卷弯曲/褶皱 | 提示压平，不强行前端展平 |
| 权限拒绝 | 明确提示 |
| 非 HTTPS | 明确提示 |
| 上传失败 | 保留图片，可重试 |

### 13.3 验收指标

- 检测循环 ≥ 4fps，视频预览不掉帧。
- 纯色/对比明显桌面下，自动抓拍成功率 ≥ 80%，误触发率 ≤ 10%。
- 矫正后试卷图进入现有切题链路，题目切分成功率相比原始拍照明显提升。
- 自动捕获可关闭，手动捕获可用。
- 现有上传接口兼容，后端流水线零改动。
- 无 OpenCV Mat 内存泄漏。

---

## 14. 任务拆分（交给 Trae/DeepSeek 按顺序实现）

### Task 1：初始化模块与类型

- 创建 `src/scanner/types.ts`、`config.ts`。
- 定义 `Quad`、`ScannerConfig`、`ScanMetadata`。
- 验收：TypeScript 编译通过。

### Task 2：摄像头服务

- 实现 `camera.ts`：`startCamera(video)`、`stopCamera()`。
- 处理权限、HTTPS、无摄像头、后置摄像头约束。
- 验收：本地 HTTPS/localhost 可预览。

### Task 3：OpenCV 加载与 detectQuad

- 实现 OpenCV.js 异步加载等待。
- 实现 `detectQuad()`，返回四角或 null。
- 确保所有 Mat 释放。
- 验收：纯色桌面测试图能返回四角。

### Task 4：检测循环与高亮

- 实现降采样检测循环、overlay 绘制、引导框。
- 验收：视频上实时高亮，检测不到时清空。

### Task 5：稳定状态机

- 实现 `stability.ts`，连续稳定帧、面积过滤、引导框过滤、冷却。
- 验收：单元测试通过；手抖不误触发。

### Task 6：自动捕获与透视矫正

- 实现全分辨率帧抓取、`warpToA4()`、Blob 输出。
- 自动捕获触发后暂停检测，处理完成恢复。
- 验收：输出 A4 比例矫正图。

### Task 7：上传适配与 UI

- 实现 `uploadScan()`，兼容现有接口。
- 完成 ScannerView 页面：video、overlay、引导框、状态、手动按钮、自动开关、预览/重拍/确认。
- 验收：端到端上传成功，后端流程不变。

### Task 8：异常与性能优化

- 补齐异常处理。
- 可选：检测移入 Web Worker。
- 验收：性能指标达标，异常提示明确。

### Task 9：测试与验收

- 补单元测试和手工测试记录。
- 验收：满足第 13 节指标。

---

## 15. 给 Trae/DeepSeek 的开发指令

把以下内容作为 AI 开发约束：

```
你是前端开发工程师。请阅读 docs/frontend-scanner-spec.md，按“任务拆分”顺序实现，不要一次性生成全部代码。

要求：
1. 先输出实现计划和将修改的文件列表，确认后再写代码。
2. 严格遵循文档中的类型、配置、函数签名和验收标准。
3. 不修改现有后端接口 URL 和主文件字段；上传适配器放 src/scanner/upload.ts。
4. 不引入除 OpenCV.js、jscanify（可选）之外的新增大依赖；如需新增，先说明理由。
5. 所有 OpenCV Mat 必须在 finally 中释放。
6. 检测循环必须降采样、降频，禁止全分辨率每帧检测。
7. 自动捕获必须可关闭，手动捕获必须可用。
8. 每完成一个 Task，运行 lint/typecheck/单元测试，并输出变更摘要。
9. 不要删除或改写现有拍照上传流程；新扫描模块作为可替换的采集层接入。
10. 如果 jscanify API 与文档假设不一致，以实际安装版本为准，并在代码注释中说明。
```

---

## 16. 风险与兜底

| 风险 | 兜底 |
|---|---|
| 复杂背景误检桌面边缘 | 引导框约束 + 手动捕获 + 提示换纯色背景 |
| 阴影/光照不均 | 自适应阈值 + 重拍提示 + 后端形变矫正 |
| 试卷弯曲/褶皱 | 前端不强行展平，提示压平；后端 PaddleOCR-VL 兜底 |
| OpenCV.js 体积大/卡顿 | 异步加载 + 降采样 + Web Worker；备选 t-scanner/quannq |
| 自动误拍 | 冷却时间 + 稳定帧数阈值 + 自动捕获开关 |
| 摄像头权限/HTTPS | 部署强制 HTTPS，异常提示引导 |
| 上传接口字段不一致 | `upload.ts` 适配，不改变后端主流程 |

---

**一句话交付标准**：前端扫描层按本文档实现后，用户打开摄像头即可看到试卷高亮框，稳定后自动捕获并输出矫正后的 A4 试卷图，直接进入现有上传和切题链路；后端 Qwen2.5-VL + PaddleOCR-VL + DeepSeek 分析流程不做任何修改。