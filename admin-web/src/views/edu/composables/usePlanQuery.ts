import { computed, onActivated, onDeactivated, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planPage, planTeacherOptions, type PlanTeacher } from '@/api/course'
import { classGeneratePlan, classPage } from '@/api/student'
import { useUserStore } from '@/stores/modules/user'
import type { ClassOption, Plan } from './planShared'
import type { usePlanDetail } from './usePlanDetail'

/** 课程计划列表的取数：筛选条件、班级 / 教师选项、分页与定时刷新。 */
export function usePlanQuery(detailState: ReturnType<typeof usePlanDetail>) {
  const route = useRoute()
  const user = useUserStore()
  const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
  const admin = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(role.value))

  const filters = reactive({ classId: '', teacherId: '', dateRange: null as [string, string] | null, status: undefined as number | undefined })
  const applied = ref({ ...filters })
  const classOptions = ref<ClassOption[]>([])
  const classesLoading = ref(false)
  const filterTeachers = ref<PlanTeacher[]>([])
  const filterTeachersLoading = ref(false)
  const pageNum = ref(1)
  const pageSize = ref(10)
  const rows = ref<Plan[]>([])
  const total = ref(0)
  const loading = ref(false)
  const failed = ref(false)
  const busy = ref(false)
  let listSequence = 0
  let classSequence = 0

  const fromClass = computed(() => typeof route.query.classId === 'string' ? route.query.classId : '')
  const classLabel = computed(() => classOptions.value.find(item => item.id === applied.value.classId)?.className || '')
  const canGenerate = computed(() => admin.value && Boolean(applied.value.classId) && !applied.value.dateRange &&
    !applied.value.teacherId && applied.value.status == null && !loading.value && !failed.value && total.value === 0)

  async function searchClasses(keyword = '') {
    if (!admin.value) return
    const seq = ++classSequence
    classesLoading.value = true
    try {
      const response = await classPage({ pageNum: 1, pageSize: 40, className: keyword.trim() || undefined })
      if (seq !== classSequence) return
      const selectedClass = classOptions.value.find(row => row.id === filters.classId)
      const options: ClassOption[] = (response.data?.records || []).map((row: ClassOption) =>
        ({ id: String(row.id), className: row.className }))
      if (selectedClass && !options.some(row => row.id === selectedClass.id)) options.unshift(selectedClass)
      classOptions.value = options
    } catch { /* 请求层显示错误 */ }
    finally { if (seq === classSequence) classesLoading.value = false }
  }

  async function loadFilterTeachers() {
    if (!admin.value || filterTeachersLoading.value) return
    filterTeachersLoading.value = true
    try { filterTeachers.value = (await planTeacherOptions()).data || [] }
    catch { filterTeachers.value = [] }
    finally { filterTeachersLoading.value = false }
  }

  async function fetchPlans(background = false) {
    const seq = ++listSequence
    if (!background) loading.value = true
    failed.value = false
    try {
      const response = await planPage({ pageNum: pageNum.value, pageSize: pageSize.value,
        classId: applied.value.classId || undefined, teacherId: applied.value.teacherId || undefined,
        status: applied.value.status,
        startDate: applied.value.dateRange?.[0], endDate: applied.value.dateRange?.[1] })
      if (seq !== listSequence) return
      rows.value = (response.data?.records || []).flatMap(row => row.id == null || !row.planDate ? [] : [{
        ...row, id: String(row.id), classId: row.classId == null ? undefined : String(row.classId),
        teacherId: row.teacherId == null ? undefined : String(row.teacherId),
        studentId: row.studentId == null ? undefined : String(row.studentId), planDate: row.planDate
      }])
      const opened = detailState.detail.value
      if (background && detailState.detailVisible.value && opened) {
        const selected = rows.value.find(row => row.id === opened.id)
        if (selected && (selected.status !== opened.status || selected.operateTime !== opened.operateTime
            || selected.leaveStudentIds !== opened.leaveStudentIds)) void detailState.showDetails(selected)
      }
      total.value = Number(response.data?.total) || 0
      if (!rows.value.length && total.value > 0 && pageNum.value > 1) {
        pageNum.value = Math.ceil(total.value / pageSize.value)
        await fetchPlans()
      }
    } catch {
      if (seq === listSequence) {
        rows.value = []
        total.value = 0
        failed.value = true
      }
    } finally {
      if (seq === listSequence) loading.value = false
    }
  }

  function search() {
    applied.value = { ...filters }
    pageNum.value = 1
    void fetchPlans()
  }
  function reset() {
    Object.assign(filters, { classId: '', teacherId: '', dateRange: null, status: undefined })
    search()
  }
  watch(() => route.name === 'EduPlan' ? fromClass.value : null, id => {
    if (id == null) return
    const name = typeof route.query.className === 'string' ? route.query.className : ''
    if (id && name && !classOptions.value.some(row => row.id === id)) {
      classOptions.value.unshift({ id, className: name })
    }
    Object.assign(filters, { classId: id, teacherId: '', dateRange: null, status: undefined })
    search()
    void searchClasses()
    void loadFilterTeachers()
  }, { immediate: true })

  async function generatePlans() {
    if (busy.value || !canGenerate.value) return
    busy.value = true
    try {
      await ElMessageBox.confirm('根据该班级的日期范围和每周排课设置生成课程计划？', '生成课程计划')
      await classGeneratePlan(applied.value.classId)
      await fetchPlans()
      if (total.value) ElMessage.success('课程计划已生成')
      else if (!failed.value) ElMessage.info('该班级的排课模板没有匹配的未来课程日期')
    } catch { /* 取消确认或请求失败 */ }
    finally { busy.value = false }
  }

  let refreshTimer: number | undefined
  function refreshVisiblePlans() {
    if (route.name === 'EduPlan' && !document.hidden && !loading.value && !busy.value) void fetchPlans(true)
  }
  onActivated(() => {
    window.addEventListener('focus', refreshVisiblePlans)
    refreshTimer = window.setInterval(refreshVisiblePlans, 15000)
  })
  onDeactivated(() => {
    window.clearInterval(refreshTimer)
    window.removeEventListener('focus', refreshVisiblePlans)
  })

  return {
    role, admin, filters, applied, classOptions, classesLoading, filterTeachers, filterTeachersLoading,
    pageNum, pageSize, rows, total, loading, failed, busy, fromClass, classLabel, canGenerate,
    searchClasses, loadFilterTeachers, fetchPlans, search, reset, generatePlans
  }
}
