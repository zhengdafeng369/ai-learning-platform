<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { planPage, type CourseSchedule } from '@/api/course'

const props = defineProps<{
  teacherId: string
  classId: string | null
  from: string
  to: string
  slots: { weekDay: number; startTime: string; endTime: string }[]
}>()
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const dateFormat = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })
const range = computed(() => {
  const now = new Date()
  if (props.from && props.to) return [props.from, props.to]
  return [dateFormat.format(now), dateFormat.format(new Date(now.getTime() + 27 * 86400000))]
})
const rows = ref<CourseSchedule[]>([])
const loading = ref(false)
const failed = ref(false)
let sequence = 0

async function load() {
  const current = ++sequence
  rows.value = []
  failed.value = false
  const [startDate, endDate] = range.value
  if (!props.teacherId || !startDate || !endDate || startDate > endDate) {
    loading.value = false
    return
  }
  const teacherId = props.teacherId
  loading.value = true
  try {
    const records: CourseSchedule[] = []
    // 查询具体课次，调课后以当前日期和时间为准。
    for (let pageNum = 1; ; pageNum++) {
      const { data } = await planPage({ pageNum, pageSize: 100, teacherId, startDate, endDate })
      if (current !== sequence) return
      records.push(...data.records)
      if (!data.records.length || records.length >= Number(data.total)) break
    }
    rows.value = records.filter(row => row.planDate && [0, 1].includes(Number(row.status)))
  } catch {
    if (current === sequence) failed.value = true
  } finally {
    if (current === sequence) loading.value = false
  }
}

watch(() => [props.teacherId, ...range.value], () => void load(), { immediate: true })

function dayOf(date: string) {
  return new Date(date + 'T00:00:00Z').getUTCDay() || 7
}

function time(value: string) {
  return value.length === 5 ? value + ':00' : value
}

function overlaps(row: CourseSchedule, day: number) {
  return Boolean(props.from && props.to && row.planDate && row.planDate >= props.from && row.planDate <= props.to
    && row.planDate >= dateFormat.format()
    && (!props.classId || String(row.classId) !== props.classId)
    && row.startTime && row.endTime && props.slots.some(slot => slot.weekDay === day && slot.startTime && slot.endTime
      && slot.startTime < slot.endTime && time(slot.startTime) < time(row.endTime) && time(row.startTime) < time(slot.endTime)))
}

const groups = computed(() => weekdays.map((label, index) => {
  const day = index + 1
  const selected = props.slots.some(slot => slot.weekDay === day)
  const lessons = rows.value.filter(row => dayOf(row.planDate!) === day)
    .map(row => ({ ...row, conflict: overlaps(row, day) }))
  return { label, day, selected, lessons }
}).filter(group => group.selected || group.lessons.length)
  .sort((first, second) => Number(second.selected) - Number(first.selected) || first.day - second.day))

// 复用课表行的冲突结果，在滚动列表之外提示管理员。
const firstConflict = computed(() => groups.value.flatMap(group => group.lessons).find(row => row.conflict))
</script>

<template>
  <section v-if="teacherId" class="teacher-availability" aria-label="任课教师已排课程">
    <div v-if="firstConflict" class="availability-warning">
      <el-alert title="排课时间冲突，请调整每周上课时间" type="error" show-icon :closable="false"
        :description="`任课教师在 ${firstConflict.planDate} ${firstConflict.startTime?.slice(0, 5)}–${firstConflict.endTime?.slice(0, 5)} 已安排「${firstConflict.courseName || '课程'}」。`" />
    </div>
    <strong>任课教师已排课程</strong>
    <p class="availability-range">{{ range[0] }} 至 {{ range[1] }}<template v-if="!from || !to">（设置课程日期后按该范围查询）</template></p>
    <p v-if="loading" role="status">正在查询教师课表…</p>
    <p v-else-if="failed" role="alert">教师课表加载失败。<el-button link type="primary" @click="load">重试</el-button></p>
    <p v-else-if="!groups.length">这段时间未查到已排课程。</p>
    <div v-else class="availability-lessons" tabindex="0" aria-label="按星期显示的已排课程">
      <div v-for="group in groups" :key="group.day" class="availability-day">
        <strong>{{ group.label }}<template v-if="group.selected">（已选）</template></strong>
        <div v-if="!group.lessons.length">暂无已排课程</div>
        <div v-for="row in group.lessons" :key="row.id" class="availability-lesson">
          <span>{{ row.planDate }}　{{ row.startTime?.slice(0, 5) }}–{{ row.endTime?.slice(0, 5) }}　{{ row.courseName }}</span>
          <el-tag v-if="row.conflict" type="danger" size="small">时间冲突</el-tag>
          <el-tag v-else-if="classId && String(row.classId) === classId" type="info" size="small">本班</el-tag>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.teacher-availability { margin: 0 0 16px; padding: 12px; border: 1px solid var(--el-border-color-light); border-radius: 6px; width: 100%; }
.availability-warning { margin-bottom: 12px; overflow-wrap: anywhere; }
.availability-range { color: var(--el-text-color-secondary); margin: 0 0 4px; }
.availability-lessons { max-height: 210px; overflow-y: auto; }
.availability-day + .availability-day { margin-top: 8px; }
.availability-lesson { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; overflow-wrap: anywhere; }
</style>
