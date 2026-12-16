/**
 * 用户管理列表的组合式函数模块。
 *
 * 职责：搜索条件、分页、角色页签、机构选项与列表取数，以及机构 / 用户类型的展示格式化。
 * 依赖接口：@/api/user 的 userPage（分页查询）、getRoleList（角色页签）、getTenantListApi（机构选项）。
 * 生命周期：onMounted 时加载机构选项；列表请求用自增序号丢弃过期响应，不需要额外清理。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getRoleList, getTenantListApi, userPage } from '@/api/user'

/** 用户列表的搜索条件。 */
interface SearchForm {
  /** 用户名，支持模糊匹配。 */
  userName: string
  /** 手机号，支持模糊匹配。 */
  phone: string
  /** 账号状态：1 启用、0 停用，undefined 表示不限。 */
  status: number | undefined
  /** 用户类型（INSTITUTION / INDEPENDENT 等），undefined 表示不限。 */
  userType: string | undefined
}

/**
 * 用户管理列表的取数：搜索条件、分页、角色页签与机构选项。
 * 副作用：挂载时请求机构列表；查询、切换角色页签、重置都会刷新列表。
 * @returns 列表状态、选项与展示格式化方法（成员含义见各自声明处）。
 */
export function useUserList() {
  /** 平台管理员可选的机构列表，用于筛选或新增时选择机构。 */
  const institutions = ref<{ id: string | number; tenantName: string }[]>([])
  onMounted(async () => { institutions.value = (await getTenantListApi()).data || [] })

  /** 搜索表单的输入值，点击查询后才参与列表请求。 */
  const searchForm = reactive<SearchForm>({
    userName: '',
    phone: '',
    status: undefined,
    userType: undefined
  })

  /** 当前页的用户数据。 */
  const tableData = ref<any[]>([])
  /** 满足条件的用户总数。 */
  const total = ref(0)
  /** 列表是否在加载。 */
  const loading = ref(false)
  /** 当前角色页签的角色编码，null 表示「全部」。 */
  const selectedRole = ref<string | null>(null)
  let listRequest = 0

  /** 分页参数，与分页组件双向绑定。 */
  const pageParams = reactive({
    pageNum: 1,
    pageSize: 10
  })

  /** 后端返回的角色列表，用于补充额外角色页签。 */
  const roleList = ref<any[]>([])

  /** 角色编码到中文名的内置映射。 */
  const roleLabels: Record<string, string> = {
    SUPER_ADMIN: '超级管理员',
    ADMIN: '机构管理员',
    TENANT_ADMIN: '机构管理员',
    INSTITUTION_ADMIN: '机构管理员',
    TEACHER: '教师',
    STUDENT: '学生',
    PARENT: '家长'
  }

  /**
   * 角色页签：以四个内置角色为底，再并入后端返回的其他角色（家长与机构管理员单独处理）。
   * @returns 每项含角色编码 code 与展示名 label。
   */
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

  /**
   * 机构列展示文案：超级管理员为「平台」，独立账号为「独立账号」，
   * 其余优先显示机构名，机构 ID 存在却取不到名称时提示「机构不可用」，都没有则为「未归属机构」。
   */
  function formatInstitution(row: { role?: string; tenantName?: string; tenantId?: string | number; userType?: string }) {
    if (row.role === 'SUPER_ADMIN') return '平台'
    if (row.userType === 'INDEPENDENT' || row.userType?.startsWith('INDEPENDENT_')) return '独立账号'
    return row.tenantName || (row.tenantId && String(row.tenantId) !== '0' ? '机构不可用' : '未归属机构')
  }

  /** 用户类型编码到展示文案的映射（机构账号 / 独立账号两类）。 */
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

  /** 用户类型列展示文案：未设置时显示「未设置」，未知类型原样显示编码。 */
  function formatUserType(row: { userType?: string }) {
    const type = row.userType?.trim().toUpperCase()
    return type ? userTypeLabels[type] || type : '未设置'
  }

  /** 当前页是否包含学生，用于决定是否显示学生相关的批量操作。 */
  const hasStudent = computed(() => tableData.value.some(item => item.role === 'STUDENT'))

  // 获取用户列表
  /**
   * 拉取当前页用户列表，带上搜索条件、分页与角色页签。
   * 副作用：写 tableData / total；以自增序号丢弃过期响应，失败时提示并保留旧数据为空。
   */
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
  /** 拉取角色列表用于补充页签；失败只记录日志，不影响列表本身。 */
  const fetchRoleList = async () => {
    try {
      const res = await getRoleList()
      roleList.value = res.data || []
    } catch (error) {
      console.error('获取角色列表失败', error)
    }
  }

  // 搜索
  /** 按当前搜索条件查询：回到第 1 页并请求列表。 */
  const handleSearch = () => {
    pageParams.pageNum = 1
    fetchData()
  }

  // 重置搜索
  /** 切换角色页签并重新查询；role 为 null 表示「全部」。 */
  function selectRole(role: string | null) {
    selectedRole.value = role
    handleSearch()
  }

  /** 清空全部搜索条件与角色页签后重新查询。 */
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
