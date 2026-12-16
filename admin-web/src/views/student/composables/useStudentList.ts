/**
 * 学生列表的组合式函数模块。
 *
 * 职责：搜索条件与分页取数、机构选项、页面级权限判断（教师工作台 / 管理端 / 报告入口可见性）与删除。
 * 依赖接口：@/api/student 的 studentPage / studentDelete，@/api/user 的 getTenantListApi。
 * 生命周期：无定时器与全局监听；pageNum / pageSize 变化由内部 watch 触发重取，不需要额外清理。
 */
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentDelete, studentPage, type StudentInfo } from '@/api/student'
import { getTenantListApi } from '@/api/user'
import { schoolGrades } from '@/utils/registration'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'

/**
 * 学生列表的取数与页面权限：搜索条件、分页、机构选项与删除。
 * 副作用：进入页面时（由调用方在 onMounted 中触发）取列表；平台管理员额外请求机构列表。
 * @returns 权限判定、列表状态与操作方法（成员含义见各自声明处）。
 */
export function useStudentList() {
  const userStore = useUserStore()
  const permissions = usePermissionStore()
  /** 是否教师工作台视角（角色或用户类型为 TEACHER）。 */
  const teacherWorkspace = computed(() => (userStore.userInfo?.role || userStore.userInfo?.userType) === 'TEACHER')
  /** 是否可管理学生（增删改）：仅平台与机构管理员。 */
  const canManage = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))
  /** 是否可打开学生报告：管理员或教师。 */
  const canOpenStudentReport = computed(() => canManage.value || userStore.userInfo?.role === 'TEACHER')
  /** 学生侧写入口是否可见（还需该页未被隐藏）。 */
  const canOpenProfile = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/student'))
  /** 家长报告入口是否可见（还需该页未被隐藏）。 */
  const canOpenParentReport = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/parent'))
  /** 是否平台超级管理员。 */
  const isPlatform = () => userStore.userInfo?.role === 'SUPER_ADMIN'
  /** 批改记录入口是否可见：仅平台管理员，且 /exam/record 未被隐藏。 */
  const canOpenGradingRecords = computed(() => isPlatform() && !permissions.effective.hiddenPages.includes('/exam/record'))
  /** 机构选项，仅平台管理员需要。 */
  const institutions = ref<{ id: string | number; tenantName: string }[]>([])
  /** 拉取机构选项；非平台管理员直接跳过（只在本机构内查询）。 */
  async function loadInstitutions() {
    if (isPlatform()) institutions.value = (await getTenantListApi()).data || []
  }
  /** 当前机构名称展示：优先取用户所属机构，缺失时显示「当前登录机构」。 */
  const institutionName = computed(() => userStore.userInfo?.tenantName || '当前登录机构')

  /** 列表是否在加载。 */
  const loading = ref(false)
  /** 当前页的学生数据。 */
  const studentList = ref<StudentInfo[]>([])
  /** 学生总数。 */
  const total = ref(0)
  /** 当前页码。 */
  const pageNum = ref(1)
  /** 每页条数。 */
  const pageSize = ref(10)

  /** 搜索表单：status 为 null 表示不限状态。 */
  const searchForm = reactive({ userName: '', phone: '', idCard: '', grade: '', status: null as number | null })
  /** 年级下拉选项，来自 @/utils/registration 的校历年级。 */
  const gradeOptions = schoolGrades

  /**
   * 拉取当前页学生列表（带全部搜索条件）。
   * 副作用：写 studentList / total；失败时提示并保持 loading 归位。
   */
  const fetchList = async () => {
    loading.value = true
    try {
      const res = await studentPage({
        pageNum: pageNum.value,
        pageSize: pageSize.value,
        userName: searchForm.userName || undefined,
        phone: searchForm.phone || undefined,
        idCard: searchForm.idCard || undefined,
        grade: searchForm.grade || undefined,
        status: searchForm.status ?? undefined
      })
      studentList.value = res.data?.records || []
      total.value = Number(res.data?.total) || 0
    } catch (error: any) {
      ElMessage.error(error?.message || '加载数据失败')
    } finally {
      loading.value = false
    }
  }

  // 监听页码和每页条数变化，自动刷新
  watch([pageNum, pageSize], () => {
    fetchList()
  })

  /** 按当前条件查询：回到第 1 页。 */
  const handleSearch = () => {
    pageNum.value = 1
    fetchList()
  }

  /** 清空全部搜索条件后重新查询。 */
  const handleReset = () => {
    Object.assign(searchForm, { userName: '', phone: '', idCard: '', grade: '', status: null })
    pageNum.value = 1
    fetchList()
  }

  /**
   * 删除学生：二次确认后调用接口；若删的是本页最后一条记录，则自动回到上一页。
   * @param row 列表行，只用到其中的 id 与 userName。
   * 副作用：发删除请求并提示结果；用户取消时静默返回。
   */
  const handleDelete = (row: StudentInfo) => {
    ElMessageBox.confirm(`确定删除「${row.userName}」？`, '确认', { type: 'warning' })
        .then(async () => {
          await studentDelete(row.id)
          ElMessage.success('删除成功')
          // 如果当前页没有数据了，回到上一页
          if (studentList.value.length === 1 && pageNum.value > 1) {
            pageNum.value--
          } else {
            await fetchList()
          }
        })
        .catch(() => {})
  }

  return {
    userStore, teacherWorkspace, canManage, canOpenProfile, canOpenParentReport, isPlatform, canOpenGradingRecords,
    institutions, loadInstitutions, institutionName,
    loading, studentList, total, pageNum, pageSize, searchForm, gradeOptions,
    fetchList, handleSearch, handleReset, handleDelete
  }
}
