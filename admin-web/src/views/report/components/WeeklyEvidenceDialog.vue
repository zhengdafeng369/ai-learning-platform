<script setup lang="ts">
import { computed, ref } from 'vue'
import { practiceMistakes } from '@/api/exam'
import type { MistakeRecord, StudyEvidence } from '@/api/exam'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import MathText from '@/components/MathText.vue'
import { reasonBody, reasonTag, reasonTagType } from '@/utils/errorReason'

const props = defineProps<{ managed: boolean; studentId: string }>()

const evidenceVisible = ref(false)
const evidenceTitle = ref('')
const evidenceList = ref<StudyEvidence[]>([])
const evidenceSelected = ref<MistakeRecord>()
/** 后端 write_numbers_as_strings 会把 figureCount 下发成字符串，"0" 在模板里是真值，先归一成数字。 */
const evidenceFigureCount = computed(() => Number(evidenceSelected.value?.figureCount) || 0)
const evidenceLoading = ref(false)
const evidenceFailed = ref(false)
let evidenceRequest = 0

function openEvidence(title: string, entries: StudyEvidence[]) {
  if (!entries.length) return
  evidenceTitle.value = title
  evidenceList.value = entries
  evidenceVisible.value = true
  void loadEvidence(entries[0]!)
}

async function loadEvidence(entry: StudyEvidence) {
  const id = ++evidenceRequest
  evidenceSelected.value = undefined
  evidenceFailed.value = false
  evidenceLoading.value = true
  try {
    const { data } = await practiceMistakes(1, 1, props.managed ? props.studentId : undefined,
      { practiceId: entry.practiceId, questionId: entry.questionId })
    if (id === evidenceRequest) {
      evidenceSelected.value = data.records[0]
      evidenceFailed.value = !evidenceSelected.value
    }
  } catch { if (id === evidenceRequest) evidenceFailed.value = true }
  finally { if (id === evidenceRequest) evidenceLoading.value = false }
}
function closeEvidence() {
  evidenceRequest++
  evidenceSelected.value = undefined
  evidenceVisible.value = false
}

defineExpose({ open: openEvidence, close: closeEvidence })
</script>

<template>
  <el-dialog v-model="evidenceVisible" :title="evidenceTitle" width="min(840px, 94vw)" @close="closeEvidence">
    <div class="evidence-options">
      <el-button v-for="entry in evidenceList" :key="entry.practiceId + ':' + entry.questionId" size="small"
                 :type="evidenceSelected?.questionId === entry.questionId ? 'primary' : 'default'"
                 @click="loadEvidence(entry)">{{ entry.title }} · 第 {{ entry.questionNo }} 题</el-button>
    </div>
    <div v-loading="evidenceLoading" class="evidence-detail">
      <template v-if="evidenceSelected">
        <QuestionText :content="evidenceSelected.content || ''" />
        <QuestionFigures v-if="evidenceFigureCount || evidenceSelected.hasCrop"
                         :practice-id="evidenceSelected.practiceId" :question-id="evidenceSelected.questionId"
                         :count="evidenceFigureCount" :has-crop="evidenceSelected.hasCrop" />
        <el-descriptions :column="1" border>
          <el-descriptions-item label="学生作答"><MathText :text="evidenceSelected.studentAnswer || '—'" /></el-descriptions-item>
          <el-descriptions-item label="标准答案"><MathText :text="evidenceSelected.standardAnswer || '—'" /></el-descriptions-item>
          <el-descriptions-item label="错因分析">
            <template v-if="reasonTag(evidenceSelected.errorReason)">
              <el-tag size="small" :type="reasonTagType(evidenceSelected.errorReason)">
                {{ reasonTag(evidenceSelected.errorReason) }}
              </el-tag>
              <MathText :text="reasonBody(evidenceSelected.errorReason) || '—'" />
            </template>
            <span v-else-if="['与标准答案不符', '所选选项与标准答案不同', '答案错误'].includes((evidenceSelected.errorReason || '').trim().replace(/[。！!]+$/, ''))">该题尚无具体错因分析，重新批改后可查看。</span>
            <MathText v-else :text="evidenceSelected.errorReason || '—'" />
          </el-descriptions-item>
        </el-descriptions>
      </template>
      <el-empty v-else-if="evidenceFailed" description="这道题的记录暂不可用" />
    </div>
  </el-dialog>
</template>

<style scoped src="../weekly-profile.css"></style>
