import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getRoleList, getTenantListApi, userPage } from '@/api/user'

interface SearchForm {
  userName: string
  phone: string
  status: number | undefined
  userType: string | undefined
}

/** 用户管理列表的取数：搜索条件、分页、角色页签与机构选项。 */
export function useUserList() {
  const institutions = ref<{ id: string | number; tenantName: string }[]>([])
  onMounted(async () => { institutions.value = (await getTenantListApi()).data || [] })

  const searchForm = reactive<SearchForm>({
    userName: '',
    phone: '',
    status: undefined,
    userType: undefined
  })

  const tableData = ref<any[]>([])
  const total = ref(0)
  const loading = ref(false)
  const selectedRole = ref<string | null>(null)
  let listRequest = 0

  const pageParams = reactive({
    pageNum: 1,
    pageSize: 10
  })

  const roleList = ref<any[]>([])

  const roleLabels: Record<string, string> = {
    SUPER_ADMIN: '超级管理员',
    ADMIN: '机构管理员',
    TENANT_ADMIN: '机构管理员',
    INSTITUTION_ADMIN: '机构管理员',
    TEACHER: '教师',
    STUDENT: '学生',
    PARENT: '家长'
  }

  const roleTabs = computed(() => {
    const labels = new Map<string, string>(['SUPER_ADMIN', 'ADMIN', 'TEACHER', 'STUDENT']
      .map(code => [code, roleLabels[code] ?? code] as const))
    for (const item of roleList.value) {
      if (typeof item.roleCode !== 'string') continue
      const code = item.roleCode.trim()
      if (['PARENT', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(code.toUpperCase())) continue
      if (code && !labels.has(code)) {
        labels.set(code, roleLabels[code] || item.roleName || code)
      }
    }
    return Array.from(labels, ([code, label]) => ({ code, label }))
  })

  function formatInstitution(row: { role?: string; tenantName?: string; tenantId?: string | number; userType?: string }) {
    if (row.role === 'SUPER_ADMIN') return '平台'
    if (row.userType === 'INDEPENDENT' || row.userType?.startsWith('INDEPENDENT_')) return '独立账号'
    return row.tenantName || (row.tenantId && String(row.tenantId) !== '0' ? '机构不可用' : '未归属机构')
  }

  const userTypeLabels: Record<string, string> = {
    SAAS_ADMIN: '平台账号',
    INSTITUTION: '机构账号',
    ADMIN: '机构账号',
    INSTITUTION_ADMIN: '机构账号',
    INSTITUTION_TEACHER: '机构账号',
    STUDENT: '机构账号',
    INDEPENDENT: '独立账号',
    INDEPENDENT_TEACHER: '独立账号',
    INDEPENDENT_STUDENT: '独立账号'
  }

  function formatUserType(row: { userType?: string }) {
    const type = row.userType?.trim().toUpperCase()
    return type ? userTypeLabels[type] || type : '未设置'
  }

  const hasStudent = computed(() => tableData.value.some(item => item.role === 'STUDENT'))

  // 获取用户列表
  const fetchData = async () => {
    const id = ++listRequest
    loading.value = true
    try {
      const res = await userPage({
        ...searchForm,
        ...pageParams,
        ...(selectedRole.value === null ? {} : { role: selectedRole.value }),
        userName: searchForm.userName.trim() || undefined,
        phone: searchForm.phone.trim() || undefined
      })
      if (id !== listRequest) return
      tableData.value = res.data.records || []
      total.value = res.data.total || 0
    } catch (error) {
      if (id !== listRequest) return
      console.error('获取用户列表失败', error)
      ElMessage.error('获取用户列表失败')
    } finally {
      if (id === listRequest) loading.value = false
    }
  }

  // 获取角色列表
  const fetchRoleList = async () => {
    try {
      const res = await getRoleList()
      roleList.value = res.data || []
    } catch (error) {
      console.error('获取角色列表失败', error)
    }
  }

  // 搜索
  const handleSearch = () => {
    pageParams.pageNum = 1
    fetchData()
  }

  // 重置搜索
  function selectRole(role: string | null) {
    selectedRole.value = role
    handleSearch()
  }

  const resetSearch = () => {
    selectedRole.value = null
    searchForm.userName = ''
    searchForm.phone = ''
    searchForm.status = undefined
    searchForm.userType = undefined
    handleSearch()
  }

  return {
    institutions, searchForm, tableData, total, loading, selectedRole, pageParams, roleList,
    roleLabels, roleTabs, formatInstitution, formatUserType, hasStudent,
    fetchData, fetchRoleList, handleSearch, selectRole, resetSearch
  }
}
