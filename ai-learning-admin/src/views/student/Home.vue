<script setup lang="ts">
import { computed, onActivated, onMounted, ref } from 'vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { studentPapers, type ClassPaper } from '@/api/classPapers'
import { practiceRecords, weeklyStudy, type PracticeRecord, type StudyPoint } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePermissionStore } from '@/stores/permission'

const permissions = usePermissionStore()
const visible = (path: string) => !permissions.effective.hiddenPages.includes(path)
const canUpload = computed(() => visible('/exam/upload') && !permissions.effective.readOnlyPages.includes('/exam/upload'))
const canViewPapers = computed(() => visible('/exam/class-papers'))
const canViewResults = computed(() => visible('/exam/record') && visible('/exam/result'))
const canViewReport = computed(() => visible('/report/mine'))
const canViewReview = computed(() => visible('/review'))
const papers = ref<ClassPaper[]>()
const results = ref<PracticeRecord[]>()
const priority = ref<StudyPoint | null>()
const loading = ref(false)

const subjects: Record<string, string> = practiceSubjects
const subjectLabel = (key: string) => subjects[key] ?? key
const dueTime = (paper: ClassPaper) => paper.dueAt ? Date.parse(paper.dueAt + '+08:00') : Infinity
const pending = computed(() => (papers.value ?? [])
  .filter(paper => (!paper.practiceId && dueTime(paper) > Date.now()) || Number(paper.practiceStatus) === 3)
  .sort((left, right) => dueTime(left) - dueTime(right)))
const latest = computed(() => results.value?.find(record => Number(record.status) === 2))
const waiting = computed(() => results.value?.some(record => [0, 1].includes(Number(record.status))))

async function load() {
  if (loading.value) return
  loading.value = true
  try {
    await Promise.allSettled([
      canViewPapers.value && studentPapers().then(response => { papers.value = response.data }),
      canViewResults.value && practiceRecords(1, 20).then(response => {
        results.value = (response.data?.data ?? response.data)?.records ?? []
      }),
      canViewReport.value && canViewReview.value && weeklyStudy({}).then(({ data }) => {
        priority.value = data.points.find(point => point.currentCount > point.currentCorrect && point.evidence.length) ?? null
      }),
    ])
  } finally { loading.value = false }
}

onMounted(load)
onActivated(load)
</script>

<template>
  <main class="student-home">
    <WorkspacePageHeader title="学习首页" description="查看待交试卷、最近批改和本周复习重点。">
      <el-button v-if="canUpload" type="primary" @click="$router.push({ name: 'ExamUpload' })">上传试卷</el-button>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </WorkspacePageHeader>

    <div class="home-grid" v-loading="loading">
      <section v-if="canViewPapers" class="home-card">
        <header><h2>待交试卷</h2><span v-if="papers">{{ pending.length }} 份</span></header>
        <ul v-if="pending.length">
          <li v-for="paper in pending.slice(0, 3)" :key="paper.id">
            <strong>{{ paper.title }}</strong>
            <small>{{ Number(paper.practiceStatus) === 3 ? '批改失败，可重新提交' : paper.dueAt ? '截止 ' + paper.dueAt.replace('T', ' ').slice(0, 16) : '无提交截止时间' }}</small>
          </li>
        </ul>
        <p v-else-if="papers">当前没有待交试卷。</p>
        <p v-else-if="!loading">待交试卷暂未加载。</p>
        <RouterLink :to="{ name: 'StudentClassPapers' }">查看班级试卷</RouterLink>
      </section>

      <section v-if="canViewResults" class="home-card">
        <header><h2>最近批改</h2></header>
        <template v-if="latest">
          <strong>{{ latest.title }}</strong>
          <small>{{ subjectLabel(latest.subject) }} · 已完成批改</small>
          <RouterLink :to="{ name: 'ExamResult', query: { practiceId: latest.id } }">查看批改结果</RouterLink>
        </template>
        <p v-else-if="waiting">最近上传的试卷正在等待批改结果。</p>
        <p v-else-if="results">最近的上传记录暂无已完成批改的试卷。</p>
        <p v-else-if="!loading">批改记录暂未加载。</p>
        <RouterLink :to="{ name: 'ExamRecord' }">全部批改记录</RouterLink>
      </section>

      <section v-if="canViewReview" class="home-card">
        <header><h2>复习重点</h2></header>
        <template v-if="priority">
          <strong>{{ priority.name }}</strong>
          <small>{{ subjectLabel(priority.subject) }} · 本周答对 {{ priority.currentCorrect }}/{{ priority.currentCount }} 题</small>
        </template>
        <p v-else-if="priority === null">本周暂无明确的薄弱知识点，可以回顾以前的错题。</p>
        <p v-else-if="canViewReport && !loading">本周复习重点暂未加载。</p>
        <RouterLink :to="{ name: 'Review' }">查看复习任务</RouterLink>
        <RouterLink v-if="canViewReport" :to="{ name: 'ReportMine' }">我的学情报告</RouterLink>
      </section>
    </div>
  </main>
</template>

<style scoped>
.student-home { display: grid; gap: 20px; }
.home-grid { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(min(100%, 245px), 1fr)); }
.home-card { display: flex; align-items: flex-start; flex-direction: column; gap: 8px; padding: 20px; min-width: 0; border: 1px solid var(--el-border-color-light); border-radius: 14px; background: var(--el-bg-color); }
.home-card header { display: flex; align-items: center; justify-content: space-between; width: 100%; gap: 12px; }
.home-card h2 { font-size: 1.15rem; margin: 0 0 4px; }
.home-card ul { list-style: none; padding: 0; margin: 0; }
.home-card li { padding: 6px 0; }
.home-card p { margin: 0; }
.home-card small { display: block; color: var(--el-text-color-secondary); margin-top: 3px; }
.home-card a { color: var(--el-color-primary); font-weight: 600; }
</style>
