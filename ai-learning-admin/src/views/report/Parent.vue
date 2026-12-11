<script setup lang="ts">
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { weeklyStudy, type WeeklyStudy } from '@/api/exam'
import { studentDetail } from '@/api/student'
import { practiceSubjects } from '@/api/practiceSubjects'

const route = useRoute()
const router = useRouter()
const subjectLabels: Record<string, string> = practiceSubjects
const studentName = ref('')
const report = ref<WeeklyStudy>()
const loading = ref(false)
const failed = ref(false)
let active = false
let revision = 0

const studentId = computed(() => typeof route.query.studentId === 'string' ? route.query.studentId : '')
const week = computed(() => typeof route.query.week === 'string' ? route.query.week : '')
const accuracy = (correct: number, total: number) => total ? `${Math.round(correct / total * 100)}%` : '—'
const hasResults = computed(() => Boolean(report.value?.current.graded))
const causes = computed(() => (report.value?.causes || []).filter(cause => cause.current > 0)
  .sort((a, b) => b.current - a.current).slice(0, 5))
const progress = computed(() => (report.value?.points || []).filter(point =>
  point.currentCount > 0 && point.currentCorrect === point.currentCount &&
  point.historicalCount > point.historicalCorrect).slice(0, 5))
const priorities = computed(() => (report.value?.points || []).filter(point => point.currentCount > point.currentCorrect)
  .sort((a, b) => {
    const tier = (name: string) => ({ 基础: 0, 进阶: 1, 拓展: 2 }[name] ?? 3)
    return tier(a.tier) - tier(b.tier) || (b.currentCount - b.currentCorrect) - (a.currentCount - a.currentCorrect)
  }).slice(0, 5))

async function load() {
  if (!active || route.name !== 'ReportParent' || !studentId.value) return
  const request = ++revision
  studentName.value = ''
  report.value = undefined
  failed.value = false
  loading.value = true
  try {
    const [student, study] = await Promise.all([
      studentDetail(studentId.value),
      weeklyStudy({ studentId: studentId.value, week: week.value || undefined })
    ])
    if (request !== revision) return
    studentName.value = student.data.userName
    report.value = study.data
  } catch { if (request === revision) failed.value = true }
  finally { if (request === revision) loading.value = false }
}

function chooseWeek(date?: string | null) {
  void router.push({ name: 'ReportParent', query: { studentId: studentId.value, week: date || undefined } })
}
function backToStudents() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'StudentList') router.back()
  else void router.push({ name: 'StudentList' })
}
function printReport() { window.print() }

watch([studentId, week], load)
onActivated(() => { active = true; void load() })
onDeactivated(() => { active = false; revision++ })
</script>

<template>
  <main class="parent-report" v-loading="loading">
    <div class="parent-toolbar">
      <el-button @click="backToStudents">返回学生列表</el-button>
      <el-date-picker :model-value="week" type="date" value-format="YYYY-MM-DD"
        placeholder="选择报告周" aria-label="报告周" :disabled-date="(date: Date) => date > new Date()"
        @update:model-value="chooseWeek" />
      <el-button v-if="week" @click="chooseWeek()">回到本周</el-button>
      <el-button v-if="report" type="primary" @click="printReport">打印或保存 PDF</el-button>
    </div>
    <el-alert v-if="failed" title="家长报告加载失败" type="error" :closable="false">
      <el-button link @click="load">重新加载</el-button>
    </el-alert>
    <article v-if="report" class="parent-sheet">
      <header>
        <h1>{{ studentName }} · 学习周报</h1>
        <p>{{ report.current.from }} 至 {{ report.current.to }}　对比 {{ report.previous.from }} 至 {{ report.previous.to }}</p>
      </header>
      <section>
        <h2>本周学习概况</h2>
        <div class="parent-metrics">
          <div><strong>{{ report.current.papers }}</strong><span>批改记录</span><small>上周 {{ report.previous.papers }}</small></div>
          <div><strong>{{ report.current.papersWithResults }}</strong><span>有逐题结果的试卷</span><small>上周 {{ report.previous.papersWithResults }}</small></div>
          <div><strong>{{ report.current.graded }}</strong><span>已批改题数</span><small>上周 {{ report.previous.graded }}</small></div>
          <div><strong>{{ accuracy(report.current.correct, report.current.graded) }}</strong><span>题目正确率</span><small>上周 {{ accuracy(report.previous.correct, report.previous.graded) }}</small></div>
        </div>
        <p v-if="!hasResults">本周暂无逐题批改结果，可在有新结果后查看错因和知识点变化。</p>
      </section>
      <section v-if="report.latest">
        <h2>最近一次有逐题结果的试卷</h2>
        <p>{{ report.latest.title }}　答对 {{ report.latest.correct }} / {{ report.latest.graded }} 题</p>
        <ul v-if="report.latest.improvement.length"><li v-for="item in report.latest.improvement" :key="item">{{ item }}</li></ul>
      </section>
      <section v-if="hasResults">
        <h2>主要错因</h2>
        <table v-if="causes.length">
          <thead><tr><th>错因</th><th>本周</th><th>上周</th></tr></thead>
          <tbody><tr v-for="cause in causes" :key="cause.name"><td>{{ cause.name }}</td><td>{{ cause.current }}</td><td>{{ cause.previous }}</td></tr></tbody>
        </table>
        <p v-else>本周暂无可统计的错因。</p>
      </section>
      <section v-if="progress.length">
        <h2>本周进步</h2>
        <ul><li v-for="point in progress" :key="point.id">{{ point.name }}（{{ subjectLabels[point.subject] || point.subject }}）本周答对 {{ point.currentCorrect }} / {{ point.currentCount }} 题，建议继续复练巩固。</li></ul>
      </section>
      <section v-if="priorities.length">
        <h2>下周复习重点</h2>
        <ul><li v-for="point in priorities" :key="point.id">{{ point.tier }} · {{ point.name }}。复做本周相关错题，订正后用自己的话说明解题步骤。</li></ul>
      </section>
    </article>
  </main>
</template>

<style scoped>
.parent-report { max-width: 960px; margin-inline: auto; }
.parent-toolbar, .parent-metrics { display: flex; flex-wrap: wrap; gap: 12px; }
.parent-toolbar { margin-bottom: 18px; }
.parent-toolbar .el-button { margin-left: 0; }
.parent-sheet { background: white; padding: clamp(16px, 4vw, 36px); border: 1px solid var(--el-border-color-light); border-radius: 12px; overflow-wrap: anywhere; }
.parent-sheet header { border-bottom: 2px solid #206273; padding-bottom: 12px; }
.parent-sheet section { margin-block: 22px; }
.parent-sheet h1 { margin: 0; color: #184857; }
.parent-sheet h2 { font-size: 18px; }
.parent-sheet li { margin-block: 6px; }
.parent-metrics > div { flex: 1 1 140px; padding: 12px; background: #edf5f7; border-radius: 6px; }
.parent-metrics strong, .parent-metrics span, .parent-metrics small { display: block; }
.parent-metrics strong { font-size: 24px; color: #184857; }
.parent-metrics small { margin-top: 4px; color: #4b5563; }
.parent-sheet table { width: 100%; border-collapse: collapse; }
.parent-sheet th, .parent-sheet td { padding: 8px; border-bottom: 1px solid #e2e8f0; text-align: left; }
@media print {
  :global(body:has(.parent-report) .layout-aside), :global(body:has(.parent-report) .layout-header), .parent-toolbar { display: none !important; }
  :global(body:has(.parent-report) .layout-container), :global(body:has(.parent-report) .layout-content) { height: auto !important; overflow: visible !important; padding: 0; background: white; }
  .parent-sheet { border: 0; padding: 0; }
  .parent-sheet section { break-inside: avoid; }
}
</style>
