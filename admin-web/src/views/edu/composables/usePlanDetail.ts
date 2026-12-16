import { computed, ref } from 'vue'
import { planStudents, type PlanStudent } from '@/api/course'
import type { Plan } from './planShared'

/** 课程计划详情的取数：选中行、本课学生名单与请假名单。 */
export function usePlanDetail() {
  const detail = ref<Plan>()
  const detailVisible = ref(false)
  const roster = ref<PlanStudent[]>([])
  const rosterLoading = ref(false)
  const rosterFailed = ref(false)
  const enrolled = computed(() => roster.value.filter(student => student.enrolled))
  const onLeave = computed(() => roster.value.filter(student => student.onLeave))
  const latestLeave = computed(() => {
    const ids = detail.value?.latestLeaveStudentIds
    if (ids == null) return onLeave.value.length === 1 ? onLeave.value : []
    const changed = new Set(ids.split(',').filter(Boolean))
    return roster.value.filter(student => changed.has(student.id))
  })
  let detailSequence = 0

  async function showDetails(row: Plan) {
    const seq = ++detailSequence
    detail.value = row
    roster.value = []
    rosterFailed.value = false
    rosterLoading.value = true
    detailVisible.value = true
    try {
      const response = await planStudents(row.id)
      if (seq === detailSequence) roster.value = response.data || []
    } catch {
      if (seq === detailSequence) rosterFailed.value = true
    } finally {
      if (seq === detailSequence) rosterLoading.value = false
    }
  }

  return { detail, detailVisible, roster, rosterLoading, rosterFailed, enrolled, onLeave, latestLeave, showDetails }
}
