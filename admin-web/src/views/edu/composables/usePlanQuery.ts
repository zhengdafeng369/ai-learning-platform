/**
 * 课程计划列表的组合式函数模块。
 *
 * 职责：筛选条件（班级 / 教师 / 日期 / 状态）、班级与教师选项、分页取数、按班级生成计划，
 * 以及页面激活期间的静默刷新。
 * 依赖接口：@/api/course 的 planPage / planTeacherOptions，@/api/student 的 classPage / classGeneratePlan。
 * 生命周期：onActivated 注册 window 的 focus 监听与 15 秒定时刷新，onDeactivated 中注销并清除，
 * 因此只在被 keep-alive 缓存时生效；组件卸载时同样会触发 deactivated，无需额外清理。
 */
import { computed, onActivated, onDeactivated, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planPage, planTeacherOptions, type PlanTeacher } from '@/api/course'
import { classGeneratePlan, classPage } from '@/api/student'
import { useUserStore } from '@/stores/modules/user'
import type { ClassOption, Plan } from './planShared'
import type { usePlanDetail } from './usePlanDetail'

/**
 * 课程计划列表的取数：筛选条件、班级 / 教师选项、分页与定时刷新。
 * @param detailState 详情弹层状态（来自 usePlanDetail），后台刷新时用它比对并同步已打开的详情。
 * @returns 筛选、分页、选项与操作方法（成员含义见各自声明处）。
 */
export function usePlanQuery(detailState: ReturnType<typeof usePlanDetail>) {
  const route = useRoute()
  const user = useUserStore()
  /** 当前角色编码，store 缺失时回退到 localStorage。 */
  const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
  /** 是否管理端角色：只有管理端才能按班级 / 教师筛选与生成计划。 */
  const admin = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(role.value))

  /** 筛选表单的输入值（尚未生效）。 */
  const filters = reactive({ classId: '', teacherId: '', dateRange: null as [string, string] | null, status: undefined as number | undefined })
  /** 已生效的筛选条件快照，取数与生成计划都读这一份。 */
  const applied = ref({ ...filters })
  /** 班级下拉选项。 */
  const classOptions = ref<ClassOption[]>([])
  /** 班级选项是否在加载。 */
  const classesLoading = ref(false)
  /** 教师筛选下拉选项。 */
  const filterTeachers = ref<PlanTeacher[]>([])
  /** 教师选项是否在加载。 */
  const filterTeachersLoading = ref(false)
  /** 当前页码。 */
  const pageNum = ref(1)
  /** 每页条数。 */
  const pageSize = ref(10)
  /** 当前页的课程计划行。 */
  const rows = ref<Plan[]>([])
  /** 满足筛选条件的总条数。 */
  const total = ref(0)
  /** 列表是否在加载（后台刷新不置真，避免页面闪动）。 */
  const loading = ref(false)
  /** 本次查询是否失败（失败时隐藏生成计划入口）。 */
  const failed = ref(false)
  /** 操作进行中（生成计划等），用于禁用按钮。 */
  const busy = ref(false)
  let listSequence = 0
  let classSequence = 0

  /** 路由上带的班级 ID（从班级页跳转过来时用于预置筛选）。 */
  const fromClass = computed(() => typeof route.query.classId === 'string' ? route.query.classId : '')
  /** 已选班级的名称，用于标题展示。 */
  const classLabel = computed(() => classOptions.value.find(item => item.id === applied.value.classId)?.className || '')
  /** 是否可生成计划：管理端、只按班级筛选、当前无数据且不在加载或失败态。 */
  const canGenerate = computed(() => admin.value && Boolean(applied.value.classId) && !applied.value.dateRange &&
    !applied.value.teacherId && applied.value.status == null && !loading.value && !failed.value && total.value === 0)

  /**
   * 按名称搜索班级选项（仅管理端，取前 40 条）。
   * @param keyword 班级名关键字，空串表示取默认前 40 条。
   * 副作用：写 classOptions，并保留当前已选班级，避免选项被搜索结果冲掉。
   */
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

  /** 加载教师筛选选项（仅管理端，已在加载中则跳过）。 */
  async function loadFilterTeachers() {
    if (!admin.value || filterTeachersLoading.value) return
    filterTeachersLoading.value = true
    try { filterTeachers.value = (await planTeacherOptions()).data || [] }
    catch { filterTeachers.value = [] }
    finally { filterTeachersLoading.value = false }
  }

  /**
   * 拉取当前页的课程计划。
   * @param background 为真表示静默刷新（不显示 loading）；数据变化时同步刷新已打开的详情。
   * 副作用：写 rows / total / failed；页码越界时自动回跳到最后一页重取。
   */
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

  /** 应用筛选条件并回到第 1 页查询。 */
  function search() {
    applied.value = { ...filters }
    pageNum.value = 1
    void fetchPlans()
  }
  /** 清空全部筛选条件后重新查询。 */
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

  /**
   * 按班级生成课程计划：二次确认后调用后端，再刷新列表。
   * 副作用：发请求、提示结果；无可生成的未来日期时给出说明而不是报错。
   */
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
  /** 静默刷新：仅在课程计划页、页面可见且没有在途请求时后台重取。 */
  function refreshVisiblePlans() {
    if (route.name === 'EduPlan' && !document.hidden && !loading.value && !busy.value) void fetchPlans(true)
  }
  // 页面激活时挂上窗口聚焦监听与 15 秒定时刷新，离开时注销，避免后台空跑请求。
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
