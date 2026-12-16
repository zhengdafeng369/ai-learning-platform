import { reactive, ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planStudents, planTeachers, scheduleUpdate, type PlanStudent, type PlanTeacher } from '@/api/course'
import { recordPage } from '@/api/classRecord'
import { time, type Action, type Plan } from './planShared'

/** 课程计划的操作：请假 / 调课 / 取消、签到确认下课与上课记录。 */
export function usePlanOperations(busy: Ref<boolean>, refresh: () => Promise<void>) {
  const recordPlan = ref<Plan>()
  const recordVisible = ref(false)
  const recordLoading = ref(false)
  const recordFailed = ref(false)
  const recordPageNum = ref(1)
  const recordTotal = ref(0)
  type Attendance = { id: string; studentName?: string; status: number; actualStartTime?: string; actualEndTime?: string }
  const attendance = ref<Attendance[]>([])
  let recordSequence = 0
  const selected = ref<Plan>()
  const action = ref<Action>('LEAVE')
  const actionVisible = ref(false)
  const optionsLoading = ref(false)
  const optionsFailed = ref(false)
  const teachers = ref<PlanTeacher[]>([])
  const students = ref<PlanStudent[]>([])
  const form = reactive({ reason: '', studentIds: [] as string[], planDate: '', startTime: '', endTime: '',
    teacherId: '', classroom: '' })
  let optionSequence = 0

  async function openAction(row: Plan, operation: Action) {
    const seq = ++optionSequence
    selected.value = row
    action.value = operation
    students.value = []
    teachers.value = []
    optionsFailed.value = false
    optionsLoading.value = operation !== 'CANCEL'
    Object.assign(form, { reason: '', studentIds: [], planDate: row.planDate, startTime: time(row.startTime),
      endTime: time(row.endTime), teacherId: row.teacherId || '', classroom: row.classroom || '' })
    actionVisible.value = true
    try {
      if (operation === 'LEAVE') {
        const response = await planStudents(row.id)
        if (seq === optionSequence) {
          students.value = (response.data || []).filter(item => item.enrolled)
          form.studentIds = students.value.filter(item => item.onLeave).map(item => item.id)
        }
      }
      if (operation === 'RESCHEDULE') {
        const response = await planTeachers(row.id)
        if (seq === optionSequence) {
          teachers.value = response.data || []
          if (row.teacherId && !teachers.value.some(item => item.id === row.teacherId)) form.teacherId = ''
        }
      }
    } catch {
      if (seq === optionSequence) optionsFailed.value = true
    } finally {
      if (seq === optionSequence) optionsLoading.value = false
    }
  }

  async function submitAction() {
    const row = selected.value
    if (!row || busy.value || optionsLoading.value) return
    const reason = form.reason.trim()
    if (!reason) { ElMessage.warning('请填写操作原因'); return }
    if (action.value === 'RESCHEDULE' && (!form.planDate || !form.startTime || !form.endTime ||
        form.endTime <= form.startTime || !form.teacherId)) {
      ElMessage.warning('请选择授课教师、日期和有效的上课时间')
      return
    }
    if (action.value === 'RESCHEDULE' && form.planDate === row.planDate && form.startTime === time(row.startTime) &&
        form.endTime === time(row.endTime) && form.teacherId === row.teacherId && form.classroom.trim() === (row.classroom || '')) {
      ElMessage.warning('请至少修改一项课程安排')
      return
    }
    busy.value = true
    try {
      await scheduleUpdate(row.id, { operateType: action.value, operateReason: reason,
        ...(action.value === 'LEAVE' ? { leaveStudentIds: form.studentIds.join(','), replaceLeaveStudents: true } : {}),
        ...(action.value === 'RESCHEDULE' ? { planDate: form.planDate, startTime: form.startTime,
          endTime: form.endTime, teacherId: form.teacherId, classroom: form.classroom.trim() } : {}) })
      actionVisible.value = false
      ElMessage.success('操作已保存')
      await refresh()
    } catch { /* 保留表单，便于修改冲突安排 */ }
    finally { busy.value = false }
  }

  async function changeStatus(row: Plan, operation: 'START' | 'COMPLETE') {
    if (busy.value) return
    busy.value = true
    const start = operation === 'START'
    try {
      await ElMessageBox.confirm(start ? '确认开始上课？签到后会生成本节课的上课记录。' : '确认本节课已结束？',
        start ? '签到上课' : '确认下课')
      await scheduleUpdate(row.id, { operateType: operation })
      ElMessage.success(start ? '已签到并生成上课记录' : '课程已完成')
      await refresh()
    } catch { /* 取消确认或请求失败 */ }
    finally { busy.value = false }
  }

  async function loadRecords() {
    if (!recordPlan.value) return
    const seq = ++recordSequence
    recordLoading.value = true
    recordFailed.value = false
    try {
      const response = await recordPage({ scheduleId: recordPlan.value.id, pageNum: recordPageNum.value, pageSize: 10 })
      if (seq !== recordSequence) return
      attendance.value = response.data?.records || []
      recordTotal.value = Number(response.data?.total) || 0
    } catch {
      if (seq === recordSequence) {
        attendance.value = []
        recordTotal.value = 0
        recordFailed.value = true
      }
    } finally { if (seq === recordSequence) recordLoading.value = false }
  }

  function showRecords(row: Plan) {
    recordPlan.value = row
    recordPageNum.value = 1
    attendance.value = []
    recordTotal.value = 0
    recordVisible.value = true
    void loadRecords()
  }

  return {
    recordPlan, recordVisible, recordLoading, recordFailed, recordPageNum, recordTotal, attendance,
    selected, action, actionVisible, optionsLoading, optionsFailed, teachers, students, form,
    openAction, submitAction, changeStatus, loadRecords, showRecords
  }
}
