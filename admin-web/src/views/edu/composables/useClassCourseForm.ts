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
 */
export function useClassCourseForm(refresh: () => Promise<void>) {
  const dialogVisible = ref(false)
  const dialogTitle = ref('新建班级课程')
  const saving = ref(false)
  const submitError = ref('')
  const mode = ref<'existing' | 'new' | 'edit' | 'students'>('existing')
  const existingClassId = ref('')
  const existingOptions = ref<{ id: string; className: string; gradeCode: string }[]>([])
  const loadingClasses = ref(false)
  const loadingDetails = ref(false)
  const loadingStudents = ref(false)
  let classSearch = 0
  let detailRequest = 0
  let studentSearch = 0

  const availableTeachers = ref<PersonOption[]>([])
  const currentTeachers = ref<PersonOption[]>([])
  const teacherOptions = computed<PersonOption[]>(() => [...new Map([...currentTeachers.value, ...availableTeachers.value]
    .map(teacher => [teacher.id, teacher])).values()])
  const studentResults = ref<PersonOption[]>([])
  const selectedStudents = ref<PersonOption[]>([])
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

  const fetchTeachers = async () => {
    try {
      const res = await fetchTeacherOptions()
      availableTeachers.value = res.data.records
    } catch (e) { console.error(e) }
  }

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

  const rememberSelectedStudents = (ids: string[]) => {
    selectedStudents.value = studentOptions.value.filter(student => ids.includes(student.id))
  }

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

  const switchMode = () => {
    detailRequest++
    loadingDetails.value = false
    existingClassId.value = ''
    selectedStudents.value = []
    currentTeachers.value = []
    Object.assign(formData, initialForm())
    if (mode.value === 'new') addLessonSlot()
  }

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

  const handleAdd = () => {
    dialogTitle.value = '新建班级课程'
    mode.value = 'existing'
    switchMode()
    dialogVisible.value = true
    void fetchExistingClasses()
    void fetchTeachers()
    void fetchStudents()
  }

  const handleEdit = async (row: { id: string | number }) => {
    dialogTitle.value = '编辑班级课程'
    mode.value = 'edit'
    switchMode()
    void fetchTeachers()
    void fetchStudents()
    if (await loadClass(String(row.id))) dialogVisible.value = true
  }

  const addStudents = async (row: { id: string | number }) => {
    dialogTitle.value = '调整班级学生'
    mode.value = 'students'
    switchMode()
    void fetchStudents()
    if (await loadClass(String(row.id))) dialogVisible.value = true
  }

  const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

  // 默认按上一课节结束时间排下一节，跨午休时从 14:00 开始。
  const lessonMinutes = 120
  const lunchStart = 12 * 60
  const lunchEnd = 14 * 60
  function minuteOf(time: string) {
    const [hour, minute] = time.split(':').map(Number)
    return hour! * 60 + minute!
  }
  function formatTime(minutes: number) {
    return [Math.floor(minutes / 60), minutes % 60].map(value => String(value).padStart(2, '0')).join(':')
  }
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
  function updateLessonEnd(slot: typeof formData.weekDays[number]) {
    const end = slot.startTime ? minuteOf(slot.startTime) + lessonMinutes : NaN
    slot.endTime = end < 24 * 60 ? formatTime(end) : ''
  }

  const scheduleWarnings = ref<{ room: string | null; students: string[] }>()
  const previewFailed = ref(false)
  const previewPending = ref(false)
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
