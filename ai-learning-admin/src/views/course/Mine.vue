<script setup lang="ts">
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { personalLessons, planStudents, requestLessonLeave, scheduleUpdate, type PersonalLesson, type PlanStudent } from '@/api/course'
import { useUserStore } from '@/stores/modules/user'
import { useRoute, useRouter } from 'vue-router'
import Records from './Records.vue'
import { usePermissionStore } from '@/stores/permission'

const user = useUserStore()
const router = useRouter()
const route = useRoute()
const permission = usePermissionStore()
const canOperate = computed(() => !permission.effective.readOnlyPages.includes('/course/mine'))
const isStudent = computed(() => (user.userInfo?.role || user.userInfo?.userType) === 'STUDENT')
const teacher = computed(() => user.userInfo?.role === 'TEACHER')
const useWorkspace = computed(() => isStudent.value || teacher.value)
// 用上海日期确定本周，UTC 只用于计算日历日期，避免浏览器时区影响翻周。
const calendar = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })
const today = ref(calendar.format())
function shiftDay(date: string, days: number) {
  const day = new Date(date + 'T00:00:00Z')
  day.setUTCDate(day.getUTCDate() + days)
  return day.toISOString().slice(0, 10)
}
function monday(date: string) {
  const weekday = new Date(date + 'T00:00:00Z').getUTCDay()
  return shiftDay(date, -(weekday + 6) % 7)
}
const currentWeek = computed(() => monday(today.value))
const from = computed(() => {
  const value = route.query.week
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const date = new Date(value + 'T00:00:00Z')
    if (Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value && value >= '1900-01-01' && value < '9999-01-01') {
      return monday(value)
    }
  }
  return currentWeek.value
})
const to = computed(() => shiftDay(from.value, 6))
function goWeek(date: string) {
  if (date < '1900-01-01' || date >= '9999-01-01') return
  void router.push({ name: 'MyCourseSchedule', query: { ...route.query, week: date } })
}
const showHistoryTab = computed(() => !teacher.value || !permission.effective.hiddenPages.includes('/course/record'))
const history = computed({
  get: () => showHistoryTab.value && route.query.tab === 'records',
  set: (value: boolean) => {
    const query = { ...route.query }
    if (value) query.tab = 'records'
    else delete query.tab
    void router.push({ name: 'MyCourseSchedule', query })
  }
})
const embeddedRecords = computed(() => teacher.value && history.value)
const lessons = ref<PersonalLesson[]>([])
const loading = ref(false)
const failed = ref(false)
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const days = computed(() => weekdays.map((label, index) => {
  const date = shiftDay(from.value, index)
  const entries = lessons.value.filter(lesson => lesson.date === date)
    .sort((first, second) => first.startTime.localeCompare(second.startTime))
  return { date, label, entries }
}))
const operating = ref('')
const detailVisible = ref(false)
const detail = ref<PersonalLesson>()
const roster = ref<PlanStudent[]>([])
const rosterLoading = ref(false)
const rosterFailed = ref(false)
let detailRequest = 0

async function showDetails(lesson: PersonalLesson) {
  const sequence = ++detailRequest
  detail.value = lesson
  detailVisible.value = true
  roster.value = []
  rosterFailed.value = false
  rosterLoading.value = teacher.value
  // 学生详情只使用个人课表数据，教师名单由已有的课次权限校验提供。
  if (!teacher.value) return
  try {
    const { data } = await planStudents(lesson.id)
    if (sequence === detailRequest) roster.value = data.filter(student => student.enrolled || student.onLeave)
  } catch {
    if (sequence === detailRequest) rosterFailed.value = true
  } finally {
    if (sequence === detailRequest) rosterLoading.value = false
  }
}

function closeDetails() {
  detailRequest++
  detailVisible.value = false
}

let request = 0

async function load(background = false) {
  if (embeddedRecords.value || !user.userInfo || !from.value || !to.value || from.value > to.value) return
  const sequence = ++request
  if (!background) {
    loading.value = true
    failed.value = false
  }
  try {
    const dates = { from: from.value, to: to.value }
    const { data } = await personalLessons({ ...dates, history: history.value })
    if (sequence === request) {
      failed.value = false
      lessons.value = data
      if (detailVisible.value && detail.value) {
        const updated = data.find(lesson => lesson.id === detail.value?.id)
        if (!updated) closeDetails()
        else if (teacher.value && (updated.leaveCount !== detail.value.leaveCount || updated.status !== detail.value.status)) {
          void showDetails(updated)
        } else detail.value = updated
      }
    }
  } catch {
    if (sequence === request && !background) failed.value = true
  } finally {
    if (sequence === request) loading.value = false
  }
}

async function confirmLesson(lesson: PersonalLesson) {
  const start = Number(lesson.status) === 0
  const action = start ? '签到上课' : '确认下课'
  try {
    await ElMessageBox.confirm(`确认「${lesson.courseName}」${action}？`, action)
    operating.value = lesson.id
    await scheduleUpdate(lesson.id, { operateType: start ? 'START' : 'COMPLETE' })
    ElMessage.success(start ? '已签到' : '课程已完成，可在历史记录中查看')
    await load()
  } catch {
    // The request layer displays API errors.
  } finally {
    operating.value = ''
  }
}

async function leave(lesson: PersonalLesson) {
  if (operating.value || !lesson.canRequestLeave || !canOperate.value) return
  try {
    const { value } = await ElMessageBox.prompt(`请输入「${lesson.courseName}」的请假事由`, '学生请假', {
      inputType: 'textarea', confirmButtonText: '提交请假',
      inputValidator: value => (Boolean(value?.trim()) && value.trim().length <= 200) || '请填写 1 至 200 字'
    })
    operating.value = lesson.id
    await requestLessonLeave(lesson.id, value.trim())
    ElMessage.success('已请假，课表已同步')
    await load()
  } catch { /* 请求层显示错误 */ }
  finally { operating.value = '' }
}

const statuses: Record<number, { label: string; type: 'info' | 'success' | 'warning' | 'danger' }> = {
  0: { label: '待上课', type: 'info' }, 1: { label: '已签到', type: 'success' },
  2: { label: '已取消', type: 'danger' }, 3: { label: '待处理', type: 'warning' },
  4: { label: '已完成', type: 'success' }
}
const lessonStatus = (lesson: PersonalLesson) => lesson.onLeave && Number(lesson.status) !== 2
  ? { label: '已请假', type: 'warning' as const }
  : statuses[Number(lesson.status)] ?? { label: '未知', type: 'info' as const }
let active = false
let timer: number | undefined
function refresh() {
  today.value = calendar.format()
  if (!document.hidden && !loading.value && !operating.value) void load(true)
}
onActivated(() => {
  active = true
  today.value = calendar.format()
  void load()
  window.addEventListener('focus', refresh)
  timer = window.setInterval(refresh, 15000)
})
onDeactivated(() => {
  active = false
  closeDetails()
  request++
  loading.value = false
  window.removeEventListener('focus', refresh)
  window.clearInterval(timer)
})
watch(() => user.userInfo, closeDetails)
watch(history, closeDetails)
watch([from, history, () => user.userInfo], () => {
  closeDetails()
  lessons.value = []
  request++
  loading.value = false
  if (active) void load()
})
</script>

<template>
  <section :class="{ 'role-workspace workspace-schedule': useWorkspace }">
    <WorkspacePageHeader v-if="useWorkspace" title="我的课表" :description="teacher ? '按周查看授课安排、学生请假和上课记录。' : '按周查看上课时间、教室和课程状态。'">
      <el-radio-group v-if="showHistoryTab" v-model="history" aria-label="课表视图">
        <el-radio-button :value="false">课程安排</el-radio-button>
        <el-radio-button :value="true">上课记录</el-radio-button>
      </el-radio-group>
    </WorkspacePageHeader>
    <el-card :shadow="useWorkspace ? 'never' : 'always'">
      <template v-if="!useWorkspace" #header><strong>我的课表</strong></template>
      <el-radio-group v-if="!useWorkspace && showHistoryTab" v-model="history" class="schedule-filters" aria-label="课表视图">
        <el-radio-button :value="false">课程安排</el-radio-button>
        <el-radio-button :value="true">上课记录</el-radio-button>
      </el-radio-group>
      <Records v-if="embeddedRecords" embedded @details="showDetails" />
      <template v-else>
        <nav class="week-navigation" aria-label="课表周次">
          <div>
            <h2 v-if="useWorkspace">{{ history ? '上课记录' : '每周课程' }}</h2>
            <strong aria-live="polite">{{ from }} 至 {{ to }}</strong>
          </div>
          <el-space wrap>
            <el-button :disabled="from <= '1900-01-08'" @click="goWeek(shiftDay(from, -7))">上一周</el-button>
            <el-button :disabled="from === currentWeek" @click="goWeek(currentWeek)">回到本周</el-button>
            <el-button :disabled="from >= '9998-12-25'" @click="goWeek(shiftDay(from, 7))">下一周</el-button>
          </el-space>
        </nav>
        <p v-if="loading" role="status">正在加载课表…</p>
        <el-alert v-else-if="failed" type="error" :closable="false" title="课表加载失败">
          <el-button link type="primary" @click="load()">重试</el-button>
        </el-alert>
        <div v-else class="week-days">
          <section v-for="day in days" :key="day.date" class="schedule-day" :class="{ 'is-today': day.date === today }" :aria-label="`${day.date} ${day.label}`">
            <h3><time :datetime="day.date">{{ day.date }}</time> {{ day.label }} <el-tag v-if="day.date === today" size="small">今天</el-tag></h3>
            <p v-if="!day.entries.length" class="no-lesson">{{ history ? '暂无上课记录' : '暂无课程' }}</p>
            <ul v-else>
              <li v-for="lesson in day.entries" :key="lesson.id" class="lesson">
                <strong class="lesson-time">{{ lesson.startTime }}–{{ lesson.endTime }}</strong>
                <div class="lesson-description">
                  <strong>{{ lesson.courseName }}</strong>
                  <span>{{ lesson.teacherName || '任课教师待定' }} · {{ lesson.classroom || '教室待定' }}</span>
                </div>
                <el-space wrap>
                  <el-tag :type="lessonStatus(lesson).type">{{ lessonStatus(lesson).label }}</el-tag>
                  <el-tag v-if="lesson.onLeave && Number(lesson.status) === 4" type="success">课程已完成</el-tag>
                  <el-tag v-if="teacher && Number(lesson.leaveCount)" type="warning">{{ lesson.leaveCount }} 人请假</el-tag>
                </el-space>
                <el-space wrap class="lesson-actions">
                  <el-button link type="primary" @click="showDetails(lesson)">详情</el-button>
                  <el-button v-if="!history && canOperate && teacher && [0, 1].includes(Number(lesson.status)) && day.date <= today"
                    link type="primary" :loading="operating === lesson.id" :disabled="!!operating"
                    @click="confirmLesson(lesson)">{{ Number(lesson.status) === 0 ? '签到上课' : '确认下课' }}</el-button>
                  <el-button v-else-if="!history && canOperate && !teacher && lesson.canRequestLeave && !lesson.onLeave"
                    link type="warning" :loading="operating === lesson.id" :disabled="!!operating" @click="leave(lesson)">请假</el-button>
                </el-space>
              </li>
            </ul>
          </section>
        </div>
      </template>
      <el-dialog v-model="detailVisible" title="课程详情" width="min(560px, 94vw)" @close="closeDetails">
        <el-descriptions v-if="detail" :column="1" border>
          <el-descriptions-item label="课程">{{ detail.courseName }}</el-descriptions-item>
          <el-descriptions-item label="课程时间">{{ detail.date }}　{{ detail.startTime }}–{{ detail.endTime }}</el-descriptions-item>
          <el-descriptions-item label="任课教师">{{ detail.teacherName || '—' }}</el-descriptions-item>
          <el-descriptions-item label="教室">{{ detail.classroom || '—' }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="lessonStatus(detail).type">{{ lessonStatus(detail).label }}</el-tag>
            <el-tag v-if="detail.onLeave && Number(detail.status) === 4" class="completed-tag" type="success">课程已完成</el-tag>
          </el-descriptions-item>
          <template v-if="teacher">
            <el-descriptions-item label="请假人数">
              <el-tag :type="detail.leaveCount ? 'warning' : 'info'">{{ detail.leaveCount || 0 }} 人</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="学生名单">
              <span v-if="rosterLoading">正在加载名单…</span>
              <template v-else-if="rosterFailed">
                名单加载失败
                <el-button link type="primary" @click="showDetails(detail)">重试</el-button>
              </template>
              <el-space v-else-if="roster.length" wrap>
                <el-tag v-for="student in roster" :key="student.id" :type="student.onLeave ? 'warning' : 'info'">
                  {{ student.name }}{{ student.onLeave ? '（请假）' : '' }}
                </el-tag>
              </el-space>
              <span v-else>暂无学生名单</span>
            </el-descriptions-item>
          </template>
        </el-descriptions>
        <template #footer><el-button @click="closeDetails">返回课表</el-button></template>
      </el-dialog>
    </el-card>
  </section>
</template>

<style scoped>
.completed-tag { margin-top: 4px; }
.schedule-filters { margin-bottom: 16px; }
.week-navigation { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; margin-bottom: 16px; }
.week-days { display: grid; gap: 10px; }
.schedule-day { border: 1px solid var(--el-border-color-light); border-radius: 6px; overflow: hidden; }
.schedule-day h3 { display: flex; align-items: center; gap: 8px; font-size: 14px; margin: 0; padding: 10px 14px; background: var(--el-fill-color-light); }
.schedule-day ul { list-style: none; margin: 0; padding: 0; }
.no-lesson { margin: 0; padding: 10px 14px; color: var(--el-text-color-secondary); }
.lesson { display: grid; grid-template-columns: minmax(110px, auto) minmax(120px, 1fr) minmax(80px, auto) minmax(60px, auto); align-items: start; gap: 10px 16px; padding: 12px 14px; }
.lesson + .lesson { border-top: 1px solid var(--el-border-color-lighter); }
.lesson-time { white-space: nowrap; }
.lesson-description { display: grid; gap: 4px; min-width: 0; overflow-wrap: anywhere; }
.lesson-description span { color: var(--el-text-color-secondary); }
.workspace-schedule .week-navigation h2 { margin-bottom: 5px; }
.workspace-schedule .week-navigation strong { font-size: 14px; font-weight: 500; color: var(--el-text-color-secondary); }
.workspace-schedule .schedule-day { border-radius: 11px; }
.workspace-schedule .schedule-day h3 { background: #f0f5ef; }
.workspace-schedule .schedule-day.is-today { border-color: #aac8b4; }
.workspace-schedule .schedule-day.is-today h3 { background: #e3f0e5; }
.workspace-schedule .lesson-time { color: #245642; font-variant-numeric: tabular-nums; }
.workspace-schedule .no-lesson { font-size: 14px; }
@media (max-width: 680px) {
  .lesson { grid-template-columns: minmax(0, 1fr); }
}
</style>
