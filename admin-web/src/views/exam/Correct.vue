<script setup lang="ts">
import { ROLE } from '@/stores/permission'
import ManualGradeDialog from '@/components/ManualGradeDialog.vue'
import PracticeOriginalImages from './PracticeOriginalImages.vue'
import GradingStats from './GradingStats.vue'
import QuestionCard from './QuestionCard.vue'
import { useGrading } from './useGrading'

const {
  permissions, practiceId, listRoute, returnToList, loading, loadFailed, result, chemistry,
  editingQuestion, canEditVerdict, onVerdictSaved, originalPracticeId, preview, previewVisible,
  previewLoading, previewFailed, previewTitle, showOcrDiagnostics, showGradingDiagnostics,
  gradingIssueGroups, expandedQuestions, processing, failed, readOnly, clearPreview, openCrop,
  openOriginalFromCrop, canGenerateSimilar, readStats, gradeStats, difficultyStats
} = useGrading()
</script>

<template>
  <div class="result-container" :class="{ 'has-original-viewer': result }" v-loading="loading">
    <div class="result-header">
      <h2>识别结果</h2>
      <div>
        <el-button @click="returnToList">{{ listRoute === 'ExamRecord' ? '返回批改记录' : '返回学情报告' }}</el-button>
      </div>
    </div>
    <el-empty v-if="!loading && !result" :description="loadFailed ? '无法加载识别结果' : '暂无识别结果'" />
    <!-- 处理中：显示进度条 -->
    <div v-if="processing && result?.totalPages" class="progress-section">
      <el-progress
        :percentage="Math.round((result.processedPages ?? 0) / result.totalPages * 100)"
        :status="result.processedPages === result.totalPages ? 'success' : ''"
      />
      <p class="progress-text">正在批改：已处理 {{ result.processedPages ?? 0 }} / {{ result.totalPages }} 页，已识别 {{ result.questions?.length ?? 0 }} 题…</p>
      <p class="progress-hint">批改完成前，题目操作暂时不可用。</p>
    </div>
    <!-- 失败：显示错误信息 -->
    <el-alert
      v-if="failed && result?.gradingFailure"
      type="error"
      :closable="false"
      :title="result.gradingFailure"
      description="已保留部分识别结果，可查看下方题目。"
    />
    <p v-if="result?.similarSource" class="similar-action">
      同类解答练习 · 仿照
      <router-link :to="{ name: 'ExamResult', query: { practiceId: result.similarSource.practiceId, questionId: result.similarSource.questionId } }">
        《{{ result.similarSource.title }}》第 {{ result.similarSource.questionNo }} 题
      </router-link>
    </p>
    <el-alert v-if="showOcrDiagnostics && result?.failedPages" type="warning" :closable="false" :title="`部分页面识别失败：${result.failedPages}`" />
    <p v-if="result && permissions.role === ROLE.SUPER_ADMIN" class="similar-action">
      网上原卷：{{ result.onlineReference ? (result.onlineReference.found ? '已找到' : '未找到') : '无检索记录' }}
      <el-link v-if="result.onlineReference?.url" :href="result.onlineReference.url"
        target="_blank" rel="noopener noreferrer" type="primary">打开网上原卷</el-link>
    </p>
    <el-alert v-if="showGradingDiagnostics && result?.gradingFailure" type="error" :closable="false"
      :title="result.gradingFailure" />
    <el-card v-if="showGradingDiagnostics && gradingIssueGroups.length" class="grading-diagnostics">
      <template #header>识别诊断</template>
      <ul>
        <li v-for="group in gradingIssueGroups" :key="JSON.stringify([group.step, group.reason])">
          <strong>{{ group.step }} · {{ group.numbers.length }} 题</strong>
          <div>{{ group.reason }}</div>
          <small>题号 {{ group.numbers.join('、') }}</small>
        </li>
      </ul>
    </el-card>
    <el-card v-loading="loading" v-if="result">
      <!-- 统计口径：gradeStatus 判分结果，正确率只算已判定对错的题 -->
      <GradingStats :grade-stats="gradeStats" :read-stats="readStats" :difficulty-stats="difficultyStats" />

      <h3>逐题详情</h3>
      <el-empty v-if="!result.questions.length" description="暂无逐题结果" />
      <el-collapse v-else v-model="expandedQuestions">
        <QuestionCard v-for="(question, index) in result.questions"
          :key="question.questionId || index"
          :question="question"
          :index="index"
          :chemistry="chemistry"
          :practice-id="practiceId"
          :expanded="expandedQuestions.includes(index)"
          :can-generate-similar="canGenerateSimilar"
          :can-edit-verdict="canEditVerdict"
          :read-only="readOnly"
          :show-ocr-diagnostics="showOcrDiagnostics"
          @edit-verdict="editingQuestion = $event"
          @open-crop="openCrop"
          @view-original="originalPracticeId = practiceId"
        />
      </el-collapse>
    </el-card>
    <el-button v-if="result && practiceId" class="original-viewer-trigger" type="primary" round
      aria-haspopup="dialog" :disabled="readOnly" @click="originalPracticeId = practiceId">查看原卷</el-button>
    <ManualGradeDialog v-if="canEditVerdict && !readOnly && editingQuestion" :practice-id="practiceId"
      :question="editingQuestion" :chemistry="chemistry" verdict-only @close="editingQuestion = null" @saved="onVerdictSaved" />
    <PracticeOriginalImages v-model="originalPracticeId" />
    <el-dialog v-model="previewVisible" :title="previewTitle" width="min(90vw, 900px)" @close="clearPreview">
      <div class="crop-preview" v-loading="previewLoading">
        <img v-if="preview && !previewFailed" :src="preview" :alt="previewTitle" @error="previewFailed = true" />
        <el-empty v-else-if="previewFailed" description="切片无法加载或已清理" />
      </div>
      <template #footer>
        <el-button :disabled="readOnly" @click="openOriginalFromCrop">查看原卷</el-button>
        <el-button type="primary" @click="previewVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.result-container { padding: 20px; max-width: 1200px; }
.result-container.has-original-viewer { padding-bottom: calc(80px + env(safe-area-inset-bottom, 0px)); }
.original-viewer-trigger {
  position: fixed;
  right: calc(clamp(14px, 3vw, 36px) + env(safe-area-inset-right, 0px));
  bottom: calc(20px + env(safe-area-inset-bottom, 0px));
  z-index: 20;
  min-height: 44px;
  box-shadow: var(--el-box-shadow-light);
}
.grading-diagnostics li { margin: 0 0 12px; }
.grading-diagnostics small { color: var(--el-text-color-secondary); }
.similar-action { margin-bottom: 10px; }
.progress-section { margin: 16px 0; padding: 16px; background: var(--el-fill-color-light); border-radius: 8px; }
.progress-text { margin: 8px 0 0; color: var(--el-text-color-secondary); font-size: 14px; }
.progress-hint { margin: 4px 0 0; color: var(--el-color-warning); font-size: 13px; }
.result-header { display: flex; align-items: center; gap: 12px; }
.result-header { justify-content: space-between; }
.crop-preview { min-height: 80px; text-align: center; }
.crop-preview img { max-width: 100%; height: auto; }
.standard-answer {
  padding: 6px 10px;
  border-inline-start: 3px solid #26804f;
  border-radius: 4px;
  background: #eff8f2;
  color: #17663d;
  font-weight: 600;
}
.standard-solution {
  margin: 0;
  padding: 8px 12px 8px 30px;
  border-inline-start: 3px solid #218078;
  border-radius: 4px;
  background: #eef8f7;
  color: #184e49;
}
.standard-solution li + li { margin-top: 6px; }
.standard-solution li::marker { color: #176960; font-weight: 700; }
.error-reason { color: #9d2929; }
.paper-analysis { margin: 24px 0; }
.complexity-row { margin: 14px 0; }
.complexity-heading, .complexity-legend { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 6px 16px; }
.complexity-legend { justify-content: flex-start; font-size: 13px; margin-top: 6px; }
.complexity-legend i { display: inline-block; width: 9px; height: 9px; margin-right: 4px; border-radius: 2px; }
.complexity-bar { height: 12px; display: flex; overflow: hidden; border-radius: 6px; background: #eef1f0; margin-top: 6px; }
.paper-analysis [data-outcome="correct"] { background: #33765e; }
.paper-analysis [data-outcome="wrong"] { background: #c95f53; }
.paper-analysis [data-outcome="blank"] { background: #bf8a32; }
.paper-analysis [data-outcome="uncertain"] { background: #7b8590; }
</style>
