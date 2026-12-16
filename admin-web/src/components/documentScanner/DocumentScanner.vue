<script setup lang="ts">
import { Camera, Setting } from '@element-plus/icons-vue'
import ScanControls from './ScanControls.vue'
import ScanPreviewPanel from './ScanPreviewPanel.vue'
import ScanReviewPanel from './ScanReviewPanel.vue'
import { useDocumentScanner } from './useDocumentScanner'

const props = withDefaults(defineProps<{ disabled?: boolean; capacity?: number }>(), { capacity: 1 })
const emit = defineEmits<{ scanned: [file: File]; diagnostic: [sample: Record<string, string | number | boolean>] }>()
const {
  open, video, picker, gallery, editor, liveEditor, stage, cameraReady, settingsOpen, pageTarget, busy, automatic,
  cameraRatio, fillPreview, continuous, enhance, pages, pageLimit, waitingForNextPage, corners, heldGuide, liveGuide,
  detectionHint, error, resultUrl, sourceUrl, warnings, polygon, secureCameraPage, canKeep, closeScanner,
  selectPageTarget, updateCameraRatio, lockLiveGuide, resetLiveGuide, togglePreviewSize, resumeNextPage, openScanner,
  startCamera, takePhoto, loadPhoto, moveCorner, nudgeCorner, preview, keepScan, showBatch, retake, removePage,
  turnPage, finishBatch,
} = useDocumentScanner(props, emit)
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
        <ScanControls :busy="busy" :camera-ready="cameraReady" :pages="pages" :secure-camera-page="secureCameraPage"
          :error="error" @gallery="gallery?.click()" @shutter="cameraReady ? takePhoto() : picker?.click()"
          @batch="showBatch" @retry="startCamera" />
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
      <ScanPreviewPanel v-else-if="stage === 'preview'" :result-url="resultUrl" :warnings="warnings"
        :camera-ready="cameraReady" :busy="busy" :can-keep="canKeep"
        @adjust="stage = 'trim'" @rotate="turnPage()" @retake="retake" @keep="keepScan" />
      <ScanReviewPanel v-else :pages="pages" :busy="busy" :page-limit="pageLimit" :capacity="props.capacity"
        @rotate="turnPage" @remove="removePage" @resume="startCamera" @finish="finishBatch" />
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
.scan-editor img { display: block; width: auto; max-width: 100%; max-height: 50dvh; margin: auto; }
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
</style>
