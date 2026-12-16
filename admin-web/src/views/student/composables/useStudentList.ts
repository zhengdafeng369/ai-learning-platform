import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentDelete, studentPage, type StudentInfo } from '@/api/student'
import { getTenantListApi } from '@/api/user'
import { schoolGrades } from '@/utils/registration'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'

/** 学生列表的取数与页面权限：搜索条件、分页、机构选项与删除。 */
export function useStudentList() {
  const userStore = useUserStore()
  const permissions = usePermissionStore()
  const teacherWorkspace = computed(() => (userStore.userInfo?.role || userStore.userInfo?.userType) === 'TEACHER')
  const canManage = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))
  const canOpenStudentReport = computed(() => canManage.value || userStore.userInfo?.role === 'TEACHER')
  const canOpenProfile = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/student'))
  const canOpenParentReport = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/parent'))
  const isPlatform = () => userStore.userInfo?.role === 'SUPER_ADMIN'
  const canOpenGradingRecords = computed(() => isPlatform() && !permissions.effective.hiddenPages.includes('/exam/record'))
  const institutions = ref<{ id: string | number; tenantName: string }[]>([])
  async function loadInstitutions() {
    if (isPlatform()) institutions.value = (await getTenantListApi()).data || []
  }
  const institutionName = computed(() => userStore.userInfo?.tenantName || '当前登录机构')

  const loading = ref(false)
  const studentList = ref<StudentInfo[]>([])
  const total = ref(0)
  const pageNum = ref(1)
  const pageSize = ref(10)

  const searchForm = reactive({ userName: '', phone: '', idCard: '', grade: '', status: null as number | null })
  const gradeOptions = schoolGrades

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

  const handleSearch = () => {
    pageNum.value = 1
    fetchList()
  }

  const handleReset = () => {
    Object.assign(searchForm, { userName: '', phone: '', idCard: '', grade: '', status: null })
    pageNum.value = 1
    fetchList()
  }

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
