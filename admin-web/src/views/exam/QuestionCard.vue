<script setup lang="ts">
import { useRouter } from 'vue-router'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import SimilarExercise from '@/components/SimilarExercise.vue'
import { ROLE, usePermissionStore } from '@/stores/permission'
import type { QuestionDetail } from '@/api/exam'
import { reasonBody, reasonTag, reasonTagType } from '@/utils/errorReason'
import { difficultyLabel, displayContent, masteryLabel, questionReadStatus, referencesFigure,
  referencesTable } from './useGrading'

defineProps<{
  question: QuestionDetail
  index: number
  chemistry: boolean
  practiceId: string
  expanded: boolean
  canGenerateSimilar: boolean
  canEditVerdict: boolean
  readOnly: boolean
  showOcrDiagnostics: boolean
}>()

const emit = defineEmits<{
  'edit-verdict': [question: QuestionDetail]
  'open-crop': [question: QuestionDetail]
  'view-original': []
}>()

const router = useRouter()
const permissions = usePermissionStore()
</script>

<template>
  <el-collapse-item :name="index">
    <template #title>
      <div class="question-title">
        <strong>第 {{ question.questionNo }} 题</strong>
        <el-tag size="small" :type="questionReadStatus(question) === '未读作答' ? 'info' : 'success'">
          {{ questionReadStatus(question) }}
        </el-tag>
        <!-- 判分有问题的题直接在逐题详情里修改，不再从批改记录列表进入 -->
        <el-tooltip v-if="canEditVerdict && !readOnly" placement="top"
          content="这道题判错了？对照原卷可修改题干、答案、错因和判定结果">
          <el-button class="question-edit" link type="primary" size="small"
            @click.stop="emit('edit-verdict', question)">修改判分</el-button>
        </el-tooltip>
      </div>
    </template>
    <div v-if="canGenerateSimilar && question.questionId" class="similar-action">
        <SimilarExercise v-if="canGenerateSimilar && practiceId && question.questionId"
          :key="`${practiceId}:${question.questionId}`" :practice-id="practiceId" :question-id="question.questionId" :disabled="readOnly || !permissions.effective.similarExercise" />
    </div>
    <el-button v-if="permissions.role === ROLE.TEACHER && question.questionId &&
      !permissions.effective.hiddenPages.includes('/exam/question-bank') &&
      !permissions.effective.readOnlyPages.includes('/exam/question-bank')" link type="primary"
      :disabled="readOnly"
      @click="router.push({ name: 'TeacherQuestionBank', query: { practiceId, questionId: question.questionId } })">收藏原题</el-button>
    <template v-if="!question.originalDisplayContent && !question.content?.trim()">
      <QuestionFigures v-if="expanded && question.questionId && question.cropQuestionId"
        :practice-id="practiceId" :question-id="question.questionId" :count="0" :has-crop="true" original-only />
      <el-button v-else-if="!question.cropQuestionId && practiceId" link type="primary"
        @click="emit('view-original')">未取得题目切片，查看原卷</el-button>
    </template>
    <template v-else>
      <QuestionText :content="displayContent(question)" :chemistry="chemistry"
        :practice-id="practiceId" :question-id="question.questionId" :has-crop="Boolean(question.cropQuestionId)" />
      <QuestionFigures v-if="expanded && question.questionId
          && Number(question.figureCount) === 0
          && (referencesFigure(question.originalDisplayContent || question.content)
            || referencesTable(question.originalDisplayContent || question.content))"
        :practice-id="practiceId" :question-id="question.questionId" :count="0"
        :has-crop="Boolean(question.cropQuestionId)" :table="referencesTable(question.originalDisplayContent || question.content)" />
    </template>
    <el-descriptions :column="1" border>
      <el-descriptions-item label="难度">{{ difficultyLabel(question) }}</el-descriptions-item>
      <el-descriptions-item label="学生作答"><MathText :chemistry="chemistry" :text="question.studentAnswer || '—'" /></el-descriptions-item>
      <el-descriptions-item v-if="question.correctAnswer" label="标准答案">
        <MathText :chemistry="chemistry" :text="question.correctAnswer" />
      </el-descriptions-item>
      <el-descriptions-item v-if="question.solutionSteps?.length" label="解题步骤">
        <ol class="solution-steps">
          <li v-for="(step, stepIndex) in question.solutionSteps" :key="stepIndex">
            <MathText :chemistry="chemistry" :text="step" />
          </li>
        </ol>
      </el-descriptions-item>
      <el-descriptions-item v-if="question.knowledgePoints?.length" label="知识点">
        <ul class="knowledge-points">
          <li v-for="point in question.knowledgePoints" :key="point.name">
            {{ point.name }}<span v-if="masteryLabel(point)">（掌握情况：{{ masteryLabel(point) }}）</span>
          </li>
        </ul>
      </el-descriptions-item>
      <el-descriptions-item v-if="question.feedback" label="批改说明">
        <MathText :chemistry="chemistry" :text="question.feedback" />
      </el-descriptions-item>
      <el-descriptions-item v-if="question.errorReason" label="错因">
        <span class="reason-cell">
          <el-tag v-if="reasonTag(question.errorReason)" size="small" :type="reasonTagType(question.errorReason)">
            {{ reasonTag(question.errorReason) }}
          </el-tag>
          <MathText v-if="reasonBody(question.errorReason)" :chemistry="chemistry" :text="reasonBody(question.errorReason)" />
        </span>
      </el-descriptions-item>
      <el-descriptions-item v-if="showOcrDiagnostics && question.ocrDiagnostic" label="识别诊断">
        {{ question.ocrDiagnostic }}
      </el-descriptions-item>
      <el-descriptions-item label="试卷切片">
        <el-button v-if="question.cropQuestionId" link type="primary" :disabled="readOnly" @click="emit('open-crop', question)">查看切片</el-button>
        <span v-else>无切片</span>
      </el-descriptions-item>
    </el-descriptions>
  </el-collapse-item>
</template>

<style scoped>
.question-title { display: flex; align-items: center; gap: 12px; }
.question-edit { margin-left: auto; }
.similar-action { margin-bottom: 10px; }
.knowledge-points { list-style: none; padding: 0; margin: 0; }
.knowledge-points li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  padding: 5px 0;
}
.knowledge-points li + li { border-top: 1px solid var(--el-border-color-lighter); }
.knowledge-points strong { color: var(--el-text-color-primary); overflow-wrap: anywhere; }
.reason-cell { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 6px; }
</style>
