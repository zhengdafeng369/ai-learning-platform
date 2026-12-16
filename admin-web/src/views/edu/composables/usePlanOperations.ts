/**
 * 课程计划操作模块：请假 / 调课 / 取消、签到上课与确认下课，以及上课记录（签到名单）弹窗。
 *
 * 依赖接口：@/api/course 的 scheduleUpdate（状态与排课变更）、planStudents（可请假学生）、
 * planTeachers（可调课教师），@/api/classRecord 的 recordPage（上课记录分页）。
 * 生命周期：无定时器与全局监听；选项与记录请求都用自增序号丢弃过期响应，列表刷新交给调用方。
 */
import { reactive, ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planStudents, planTeachers, scheduleUpdate, type PlanStudent, type PlanTeacher } from '@/api/course'
import { recordPage } from '@/api/classRecord'
import { time, type Action, type Plan } from './planShared'

/**
 * 课程计划的操作：请假 / 调课 / 取消、签到确认下课与上课记录。
 * @param busy 页面级的操作中标记（与列表共用），为真时禁止重复提交。
 * @param refresh 操作成功后的列表刷新回调，由页面注入。
 * @returns 操作弹窗与上课记录弹窗的状态和提交方法（成员含义见各自声明处）。
 */
export function usePlanOperations(busy: Ref<boolean>, refresh: () => Promise<void>) {
  /** 上课记录弹窗当前对应的课程计划。 */
  const recordPlan = ref<Plan>()
  /** 上课记录弹窗是否可见。 */
  const recordVisible = ref(false)
  /** 上课记录是否在加载。 */
  const recordLoading = ref(false)
  /** 上课记录是否加载失败。 */
  const recordFailed = ref(false)
  /** 上课记录的页码。 */
  const recordPageNum = ref(1)
  /** 上课记录总条数。 */
  const recordTotal = ref(0)
  /** 上课记录中的单条签到：status 为签到状态码，实际起止时间可能为空。 */
  type Attendance = { id: string; studentName?: string; status: number; actualStartTime?: string; actualEndTime?: string }
  /** 当前页的上课记录（签到名单）。 */
  const attendance = ref<Attendance[]>([])
  let recordSequence = 0
  /** 当前正在操作的课程计划行。 */
  const selected = ref<Plan>()
  /** 当前操作类型：请假 / 调课 / 取消。 */
  const action = ref<Action>('LEAVE')
  /** 操作弹窗是否可见。 */
  const actionVisible = ref(false)
  /** 操作所需的可选项（学生 / 教师）是否在加载。 */
  const optionsLoading = ref(false)
  /** 可选项是否加载失败。 */
  const optionsFailed = ref(false)
  /** 调课时可选的授课教师。 */
  const teachers = ref<PlanTeacher[]>([])
  /** 请假时可选的班级学生（只含在读）。 */
  const students = ref<PlanStudent[]>([])
  /** 操作表单：原因、请假学生、新的日期与时间、教师与教室。 */
  const form = reactive({ reason: '', studentIds: [] as string[], planDate: '', startTime: '', endTime: '',
    teacherId: '', classroom: '' })
  let optionSequence = 0

  /**
   * 打开操作弹窗：按操作类型预取可选项（请假取学生、调课取教师），并回填当前课程信息。
   * @param row 被操作的课程计划行。
   * @param operation 操作类型，取消操作不需要额外选项。
   * 副作用：发请求；过期请求（用户已切换到别的行）不会回写选项。
   */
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

  /**
   * 提交请假 / 调课 / 取消：先做必填与「至少改一项」校验，再调用 scheduleUpdate 并刷新列表。
   * 副作用：写 busy、发请求、提示结果；失败时保留表单内容便于修正冲突。
   */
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

  /**
   * 切换课程状态：START 为签到上课（会生成本节课的上课记录），COMPLETE 为确认下课。
   * @param row 目标课程计划行。
   * @param operation 状态操作类型。
   * 副作用：二次确认、发请求、刷新列表；取消确认时不提示错误。
   */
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

  /** 拉取上课记录（每页固定 10 条），只有已选中课程时才请求。 */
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

  /** 打开上课记录弹窗：重置分页与名单后按该课程拉取记录。 */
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
