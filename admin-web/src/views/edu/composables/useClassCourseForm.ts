/**
 * 班级课程弹窗的组合式函数模块。
 *
 * 职责：新建 / 编辑班级、调整班级学生、每周上课时间编排与课表冲突预览。
 * 依赖接口：@/api/student 的 classPage / classDetail / classAddWithDetails / classUpdate /
 * classSchedulePreview、studentPage，以及 @/api/teacher 的教师选项。
 * 生命周期：无定时器与全局监听；冲突预览用 watch 的 onCleanup 取消在途请求与防抖计时，
 * 组件卸载后 watch 自动停止，无需额外清理。
 */
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { isAxiosError } from 'axios'
import {
  classAddWithDetails, classDetail, classPage, classSchedulePreview, classUpdate, studentPage
} from '@/api/student'
import { teacherOptions as fetchTeacherOptions } from '@/api/teacher'

type PersonOption = { id: string; userName: string }

/**
 * 班级课程弹窗的表单状态：已有班级与教师 / 学生选项、每周上课时间、
 * 课表冲突预览与提交。列表刷新通过 refresh 回调交回页面。
 * @param refresh 保存成功后的列表刷新回调，由页面注入（通常重新拉取班级列表）。
 * @returns 弹窗可见性、表单数据、选项列表与提交方法（成员含义见各自声明处）。
 */
export function useClassCourseForm(refresh: () => Promise<void>) {
  /** 弹窗是否可见。 */
  const dialogVisible = ref(false)
  /** 弹窗标题，按新建 / 编辑 / 调整学生切换。 */
  const dialogTitle = ref('新建班级课程')
  /** 保存请求进行中，用于禁用提交按钮。 */
  const saving = ref(false)
  /** 提交失败的错误文案，通常为后端返回的冲突原因。 */
  const submitError = ref('')
  /** 弹窗模式：existing 复用已有班级、new 新建、edit 编辑、students 仅调整学生。 */
  const mode = ref<'existing' | 'new' | 'edit' | 'students'>('existing')
  /** 选中的已有班级 ID（existing 模式必填）。 */
  const existingClassId = ref('')
  /** 可选班级列表（仅查询本页前 30 条）。 */
  const existingOptions = ref<{ id: string; className: string; gradeCode: string }[]>([])
  /** 班级选项是否在加载。 */
  const loadingClasses = ref(false)
  /** 班级详情是否在加载（加载期间禁用提交，避免用空表单覆盖）。 */
  const loadingDetails = ref(false)
  /** 学生选项是否在加载。 */
  const loadingStudents = ref(false)
  let classSearch = 0
  let detailRequest = 0
  let studentSearch = 0

  /** 可选教师（来自教师选项接口）。 */
  const availableTeachers = ref<PersonOption[]>([])
  /** 当前班级已选教师（含班主任与任课教师）。 */
  const currentTeachers = ref<PersonOption[]>([])
  /** 教师下拉的合并选项：已选教师排在前面，按 id 去重。 */
  const teacherOptions = computed<PersonOption[]>(() => [...new Map([...currentTeachers.value, ...availableTeachers.value]
    .map(teacher => [teacher.id, teacher])).values()])
  /** 学生搜索结果。 */
  const studentResults = ref<PersonOption[]>([])
  /** 已选中的学生。 */
  const selectedStudents = ref<PersonOption[]>([])
  /** 学生下拉的合并选项：已选学生在前面，按 id 去重。 */
  const studentOptions = computed<PersonOption[]>(() => [...new Map([...selectedStudents.value, ...studentResults.value]
    .map(student => [student.id, student])).values()])

  const initialForm = () => ({
    id: null as string | null,
    className: '', gradeCode: '', classType: 1,
    maxStudentCount: 30, classroom: '', description: '',
    headTeacherId: '', headTeacherClassFee: 0,
    assistantTeacherId: '', assistantTeacherHourlyRate: undefined as number | undefined,
    selectedStudentIds: [] as string[],
    startDate: '', endDate: '',
    weekDays: [] as { weekDay: number; startTime: string; endTime: string }[]
  })
  const formData = reactive(initialForm())

  /** 拉取可选教师列表；失败只记录日志，不打断弹窗。 */
  const fetchTeachers = async () => {
    try {
      const res = await fetchTeacherOptions()
      availableTeachers.value = res.data.records
    } catch (e) { console.error(e) }
  }

  /**
   * 按姓名关键字搜索学生（只查在读、前 30 条）。
   * @param query 关键字，空串表示取前 30 条。
   * 副作用：写 studentResults；过期请求的结果会被丢弃。
   */
  const fetchStudents = async (query = '') => {
    const request = ++studentSearch
    loadingStudents.value = true
    try {
      const res = await studentPage({ pageNum: 1, pageSize: 30, userName: query.trim() || undefined, status: 1 })
      if (request === studentSearch) studentResults.value = (res.data?.records || []).map((student: { id: string | number; userName: string }) => ({ ...student, id: String(student.id) }))
    } catch {
      if (request === studentSearch) studentResults.value = []
    } finally {
      if (request === studentSearch) loadingStudents.value = false
    }
  }

  /** 从当前选项里挑出指定 ID 的学生作为已选，避免只有 ID 没有姓名。 */
  const rememberSelectedStudents = (ids: string[]) => {
    selectedStudents.value = studentOptions.value.filter(student => ids.includes(student.id))
  }

  /**
   * 按班级名关键字搜索可选班级（只查启用状态的前 30 条）。
   * @param query 关键字，空串表示取前 30 条。
   * 副作用：写 existingOptions；过期请求的结果会被丢弃。
   */
  const fetchExistingClasses = async (query = '') => {
    const request = ++classSearch
    loadingClasses.value = true
    try {
      const res = await classPage({ pageNum: 1, pageSize: 30, className: query.trim() || undefined, status: 1 })
      if (request === classSearch) existingOptions.value = res.data.records.map(
        (row: { id: number | string; className: string; gradeCode: string }) => ({ ...row, id: String(row.id) })
      )
    } catch {
      if (request === classSearch) existingOptions.value = []
    } finally {
      if (request === classSearch) loadingClasses.value = false
    }
  }

  /**
   * 切换模式时重置表单与已选数据，并让在途的详情请求作废。
   * 新建模式会预置一节默认课程时间，减少手工输入。
   */
  const switchMode = () => {
    detailRequest++
    loadingDetails.value = false
    existingClassId.value = ''
    selectedStudents.value = []
    currentTeachers.value = []
    Object.assign(formData, initialForm())
    if (mode.value === 'new') addLessonSlot()
  }

  /**
   * 读取班级详情并回填表单（含学生名单、班主任与任课教师）。
   * @param id 班级 ID；为空时只清空表单，不发请求。
   * @returns 是否成功加载；请求过期或失败时返回 false，调用方据此决定是否打开弹窗。
   */
  const loadClass = async (id: string) => {
    const request = ++detailRequest
    Object.assign(formData, initialForm())
    selectedStudents.value = []
    currentTeachers.value = []
    loadingDetails.value = Boolean(id)
    if (!id) return false
    try {
      const { data: d } = await classDetail(id)
      if (request !== detailRequest) return false
      selectedStudents.value = (d.students || []).map((student: { id: string; name: string }) => ({
        id: String(student.id), userName: student.name
      }))
      currentTeachers.value = [[d.headTeacherId, d.headTeacherName], [d.assistantTeacherId, d.assistantTeacherName]]
        .filter(([teacherId]) => teacherId).map(([teacherId, name]) => ({ id: String(teacherId), userName: name || String(teacherId) }))
      Object.assign(formData, {
        id: String(d.id), className: d.className, gradeCode: d.gradeCode || '',
        classType: Number(d.classType) || 1, maxStudentCount: Number(d.maxStudentCount ?? 30),
        classroom: d.classroom || '', description: d.description || '',
        headTeacherId: d.headTeacherId ? String(d.headTeacherId) : '',
        headTeacherClassFee: Number(d.headTeacherClassFee) || 0,
        assistantTeacherId: d.assistantTeacherId ? String(d.assistantTeacherId) : '',
        assistantTeacherHourlyRate: d.assistantTeacherHourlyRate == null ? undefined : Number(d.assistantTeacherHourlyRate),
        selectedStudentIds: selectedStudents.value.map(student => student.id),
        startDate: d.startDate || '', endDate: d.endDate || '',
        weekDays: (d.weekDays || []).map((slot: { weekDay: number; startTime: string; endTime: string }) => ({ ...slot }))

      })
      return true
    } catch {
      return false
    } finally {
      if (request === detailRequest) loadingDetails.value = false
    }
  }

  /** 打开新建弹窗：重置表单并预取班级 / 教师 / 学生选项。 */
  const handleAdd = () => {
    dialogTitle.value = '新建班级课程'
    mode.value = 'existing'
    switchMode()
    dialogVisible.value = true
    void fetchExistingClasses()
    void fetchTeachers()
    void fetchStudents()
  }

  /**
   * 打开编辑弹窗：先取详情，成功后回填并显示（失败则不弹窗，避免空表单覆盖）。
   * @param row 列表行，只用到其中的 id。
   */
  const handleEdit = async (row: { id: string | number }) => {
    dialogTitle.value = '编辑班级课程'
    mode.value = 'edit'
    switchMode()
    void fetchTeachers()
    void fetchStudents()
    if (await loadClass(String(row.id))) dialogVisible.value = true
  }

  /**
   * 打开「调整班级学生」弹窗：只保留学生字段可编辑，其余字段不提交。
   * @param row 列表行，只用到其中的 id。
   */
  const addStudents = async (row: { id: string | number }) => {
    dialogTitle.value = '调整班级学生'
    mode.value = 'students'
    switchMode()
    void fetchStudents()
    if (await loadClass(String(row.id))) dialogVisible.value = true
  }

  /** 星期文案，下标 1~7 对应周一至周日（与后端的 weekDay 取值一致）。 */
  const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

  // 默认按上一课节结束时间排下一节，跨午休时从 14:00 开始。
  const lessonMinutes = 120
  const lunchStart = 12 * 60
  const lunchEnd = 14 * 60
  /** 「HH:mm」转当天分钟数，用于时间运算。 */
  function minuteOf(time: string) {
    const [hour, minute] = time.split(':').map(Number)
    return hour! * 60 + minute!
  }
  /** 当天分钟数转回「HH:mm」。 */
  function formatTime(minutes: number) {
    return [Math.floor(minutes / 60), minutes % 60].map(value => String(value).padStart(2, '0')).join(':')
  }
  /**
   * 追加一节默认课程：起始时间接在上一节之后，跨午休顺延到 14:00，
   * 超过当天 24 点则顺延到第二天 8:00。
   */
  function addLessonSlot() {
    const previous = formData.weekDays.at(-1)
    let day = previous?.weekDay ?? 1
    let start = previous?.endTime ? minuteOf(previous.endTime) : 8 * 60
    if (start < lunchEnd && start + lessonMinutes > lunchStart) start = lunchEnd
    if (start + lessonMinutes >= 24 * 60) {
      day = day % 7 + 1
      start = 8 * 60
    }
    formData.weekDays.push({ weekDay: day, startTime: formatTime(start), endTime: formatTime(start + lessonMinutes) })
  }
  /** 按固定课时长度由开始时间推算结束时间；超出当天 24 点则留空由用户填写。 */
  function updateLessonEnd(slot: typeof formData.weekDays[number]) {
    const end = slot.startTime ? minuteOf(slot.startTime) + lessonMinutes : NaN
    slot.endTime = end < 24 * 60 ? formatTime(end) : ''
  }

  /** 排课冲突预览结果：room 为教室冲突原因（无冲突为 null），students 为学生冲突描述列表。 */
  const scheduleWarnings = ref<{ room: string | null; students: string[] }>()
  /** 冲突预览请求是否失败（失败时提示用户自行核对，不阻断提交）。 */
  const previewFailed = ref(false)
  /** 冲突预览是否在请求中。 */
  const previewPending = ref(false)
  /**
   * 冲突预览的请求体：表单不完整或详情未加载完时为 null（此时不发请求）。
   * students 模式只提交学生名单，不校验教室与日期。
   */
  const previewPayload = computed(() => {
    if (!dialogVisible.value || loadingDetails.value) return null
    const { id, assistantTeacherId, classroom, startDate, endDate, selectedStudentIds, weekDays } = formData
    const studentIds = [...selectedStudentIds]
    if (mode.value === 'students') return id && studentIds.length
      ? { id, assistantTeacherId, classroom: '', studentIds } : null
    const slots = weekDays.filter(slot => slot.startTime && slot.endTime && slot.startTime < slot.endTime)
    if ((!classroom.trim() && !studentIds.length) || !startDate || !endDate || endDate < startDate || !slots.length) return null
    return { id, assistantTeacherId, classroom, studentIds, startDate, endDate, weekDays: slots.map(slot => ({ ...slot })) }
  })
  // 等输入稳定后再查，切换教室、时间或学生时丢弃旧请求的结果。
  /** 手动重试冲突预览的计数器：自增即触发上面的 watch 重新请求。 */
  const retryPreview = ref(0)
  watch([previewPayload, retryPreview], ([payload], _previous, onCleanup) => {
    scheduleWarnings.value = undefined
    previewFailed.value = false
    previewPending.value = Boolean(payload)
    if (!payload) return
    let current = true
    const timer = setTimeout(async () => {
      try {
        const { data } = await classSchedulePreview(payload)
        if (current) scheduleWarnings.value = data
      } catch {
        if (current) previewFailed.value = true
      } finally {
        if (current) previewPending.value = false
      }
    }, 300)
    onCleanup(() => {
      current = false
      clearTimeout(timer)
    })
  })

  /**
   * 提交表单：先做前端必填与时间校验，再按模式调用新增 / 更新接口。
   * 副作用：成功时提示、关闭弹窗并调用 refresh 刷新列表；失败时把后端冲突原因写入 submitError。
   */
  const handleSubmit = async () => {
    if (loadingDetails.value || saving.value) return
    submitError.value = ''
    if (scheduleWarnings.value?.students.length) {
      ElMessage.warning('请先处理学生的排课冲突')
      return
    }
    if (mode.value === 'existing' && !formData.id) { ElMessage.warning('请选择已有班级'); return }
    if (!formData.className.trim()) { ElMessage.warning('请输入班级名称'); return }
    if (mode.value === 'new' && !formData.gradeCode) { ElMessage.warning('请选择年级'); return }
    if (mode.value !== 'students' && !formData.assistantTeacherId) { ElMessage.warning('请选择任课教师'); return }
    if (mode.value !== 'students' && formData.assistantTeacherHourlyRate == null) { ElMessage.warning('请输入单节课费用'); return }
    if (formData.maxStudentCount > 0 && formData.selectedStudentIds.length > formData.maxStudentCount) { ElMessage.warning('所选学生人数超过班级上限'); return }
    if (mode.value !== 'students' && formData.weekDays.length &&
        (!formData.startDate || !formData.endDate || formData.endDate < formData.startDate ||
          formData.weekDays.some(slot => !slot.startTime || !slot.endTime || slot.endTime <= slot.startTime))) {
      ElMessage.warning('请填写有效的课程日期和每节课起止时间')
      return
    }
    saving.value = true
    try {
      const submitData = {
        className: formData.className.trim(), gradeCode: formData.gradeCode, classType: formData.classType,
        maxStudentCount: formData.maxStudentCount, classroom: formData.classroom, description: formData.description,
        headTeacherId: formData.headTeacherId || '', headTeacherClassFee: formData.headTeacherClassFee,
        assistantTeacherId: formData.assistantTeacherId, assistantTeacherHourlyRate: formData.assistantTeacherHourlyRate,
        studentIds: formData.selectedStudentIds, startDate: formData.startDate || null,
        endDate: formData.endDate || null, weekDays: formData.weekDays
      }
      if (mode.value === 'students' && formData.id) await classUpdate(formData.id, { studentIds: formData.selectedStudentIds })
      else if (mode.value === 'edit' && formData.id) await classUpdate(formData.id, submitData)
      else await classAddWithDetails({ ...submitData, id: formData.id })
      ElMessage.success(mode.value === 'new' ? '班级课程已创建' : '班级课程已保存')
      dialogVisible.value = false
      await refresh()
    } catch (error) {
      const body = isAxiosError<{ message?: string; msg?: string }>(error) ? error.response?.data : undefined
      submitError.value = body?.message || body?.msg || (error instanceof Error ? error.message : '') || '班级课程保存失败'
    } finally {
      saving.value = false
    }
  }

  return {
    dialogVisible, dialogTitle, saving, submitError, mode, existingClassId, existingOptions,
    loadingClasses, loadingDetails, loadingStudents, teacherOptions, studentOptions, formData,
    weekdays, scheduleWarnings, previewFailed, previewPending, retryPreview,
    fetchTeachers, fetchStudents, rememberSelectedStudents, fetchExistingClasses, switchMode,
    loadClass, handleAdd, handleEdit, addStudents, addLessonSlot, updateLessonEnd, handleSubmit
  }
}
