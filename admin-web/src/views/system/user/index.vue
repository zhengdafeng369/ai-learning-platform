<template>
  <div class="user-container">
    <div class="role-tabs" role="group" aria-label="按角色分类">
      <el-button :type="selectedRole === null ? 'primary' : 'default'" :aria-pressed="selectedRole === null"
                 @click="selectRole(null)">全部角色</el-button>
      <el-button v-for="item in roleTabs" :key="item.code"
                 :type="selectedRole === item.code ? 'primary' : 'default'" :aria-pressed="selectedRole === item.code"
                 @click="selectRole(item.code)">{{ item.label }}</el-button>
    </div>
    <!-- 搜索栏 -->
    <el-form :inline="true" :model="searchForm" class="search-form">
      <el-form-item label="用户名">
        <el-input v-model="searchForm.userName" placeholder="请输入用户名" clearable />
      </el-form-item>
      <el-form-item label="手机号">
        <el-input v-model="searchForm.phone" placeholder="请输入手机号" clearable />
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="searchForm.status" placeholder="请选择状态" clearable style="width: 120px;">
          <el-option :value="1" label="正常" />
          <el-option :value="0" label="禁用" />
        </el-select>
      </el-form-item>
      <el-form-item label="用户类型">
        <el-select v-model="searchForm.userType" placeholder="请选择用户类型" clearable style="width: 120px;">
          <el-option value="INSTITUTION" label="机构账号" />
          <el-option value="INDEPENDENT" label="独立账号" />
          <el-option value="SAAS_ADMIN" label="平台账号" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="resetSearch">重置</el-button>
        <el-button type="success" @click="handleAdd">新增用户</el-button>
      </el-form-item>
    </el-form>

    <!-- 表格 -->
    <el-table :data="tableData" border stripe v-loading="loading">
      <el-table-column prop="userName" label="用户名" min-width="120" />
      <el-table-column prop="phone" label="手机号" width="130" />
      <el-table-column prop="email" label="邮箱" min-width="180" />
      <el-table-column label="状态" width="80" align="center">
        <template #default="{ row }">
          <el-tag :type="Number(row.status) === 1 ? 'success' : 'danger'">
            {{ Number(row.status) === 1 ? '正常' : '禁用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="userType" label="用户类型" min-width="112" :formatter="formatUserType" />
      <el-table-column prop="role" label="权限角色" min-width="125">
        <template #default="{ row }">
          <el-tag v-if="row.role" :type="row.role === 'SUPER_ADMIN' ? 'warning' : 'info'" effect="light">
            {{ roleLabels[row.role as string] || row.role }}
          </el-tag>
          <span v-else>未分配</span>
        </template>
      </el-table-column>
      <el-table-column prop="tenantName" label="所属机构" min-width="170" :formatter="formatInstitution" />
      <el-table-column v-if="hasStudent" label="年级" width="100">
        <template #default="{ row }"><span v-if="row.role === 'STUDENT'">{{ row.grade || '未设置' }}</span></template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="160" />
      <el-table-column label="操作" fixed="right" width="260" align="center">
        <template #default="{ row }">
          <el-button link type="primary" @click="handleEdit(row)">编辑</el-button>
          <el-button link type="warning" @click="handleResetPwd(row)">重置密码</el-button>
          <el-button link type="danger" @click="handleDelete(row.id)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <AppPagination
        v-model:current-page="pageParams.pageNum"
        v-model:page-size="pageParams.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        @size-change="fetchData"
        @current-change="fetchData"
    />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="700px" destroy-on-close>
      <el-form :model="formData" label-width="100px" ref="formRef" :rules="rules">
        <el-form-item v-if="!formData.id && formData.userType === 'INSTITUTION'" label="所属机构" required>
          <el-select v-model="formData.tenantId" filterable>
            <el-option v-for="org in institutions" :key="org.id" :label="org.tenantName" :value="org.id" />
          </el-select>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="用户名" prop="userName">
              <el-input v-model="formData.userName" placeholder="请输入用户名" />
            </el-form-item>
          </el-col>
          <el-col v-if="!formData.id" :span="12">
            <el-form-item label="密码" prop="password">
              <el-input v-model="formData.password" type="password" show-password placeholder="至少 12 个字符" autocomplete="new-password" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="手机号">
              <el-input v-model="formData.phone" placeholder="请输入手机号" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱">
              <el-input v-model="formData.email" placeholder="请输入邮箱" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="身份证号">
              <el-input v-model="formData.idCard" placeholder="请输入身份证号" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="地址">
              <el-input v-model="formData.address" placeholder="请输入地址" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="性别">
              <el-radio-group v-model="formData.gender">
                <el-radio :value="0">未知</el-radio>
                <el-radio :value="1">男</el-radio>
                <el-radio :value="2">女</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="状态" prop="status">
              <el-radio-group v-model="formData.status">
                <el-radio :value="1">正常</el-radio>
                <el-radio :value="0">禁用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="用户类型" prop="userType">
              <el-input v-if="formData.id" :model-value="formatUserType(formData)" readonly />
              <el-select v-else v-model="formData.userType" placeholder="请选择用户类型" clearable @change="onUserTypeChange">
                <el-option value="INSTITUTION" label="机构账号" />
                <el-option value="INDEPENDENT" label="独立账号" />
                <el-option value="SAAS_ADMIN" label="平台账号" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col v-if="formData.id" :span="12">
            <el-form-item label="权限角色">
              <el-input :model-value="formData.role ? roleLabels[formData.role] || formData.role : '未分配'" readonly />
            </el-form-item>
          </el-col>
          <el-col v-if="formData.id" :span="12">
            <el-form-item label="所属机构">
              <el-input :model-value="formatInstitution(formData)" readonly />
            </el-form-item>
          </el-col>
          <el-col v-if="formData.role === 'STUDENT'" :span="12">
            <el-form-item label="年级">
              <el-input :model-value="formData.grade || '未设置'" readonly />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="备注">
              <el-input v-model="formData.remark" type="textarea" rows="3" placeholder="请输入备注" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitForm" :loading="submitLoading">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { validNewPassword, passwordHint } from '@/utils/registration'
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getTenantListApi } from '@/api/user'
const institutions = ref<{ id: string | number; tenantName: string }[]>([])
onMounted(async () => { institutions.value = (await getTenantListApi()).data || [] })
import {
  userPage,
  userAdd,
  userUpdate,
  userDelete,
  userDetail,
  resetPassword,
  getRoleList
} from '@/api/user'

// 类型定义
interface SearchForm {
  userName: string
  phone: string
  status: number | undefined
  userType: string | undefined   // 改为 string
}

interface FormData {
  id: number | undefined
  userName: string
  password: string
  phone: string
  email: string
  idCard: string
  address: string
  gender: number
  birthday: string
  status: number
  tenantId?: string | number
  tenantName?: string
  role?: string
  userType: string | undefined
  grade: string
  roleIds: number[]
  remark: string
}

// 搜索参数
const searchForm = reactive<SearchForm>({
  userName: '',
  phone: '',
  status: undefined,
  userType: undefined
})

// 表格数据
const tableData = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const selectedRole = ref<string | null>(null)
let listRequest = 0

// 分页参数
const pageParams = reactive({
  pageNum: 1,
  pageSize: 10
})

// 角色列表
const roleList = ref<any[]>([])

// 弹窗相关
const dialogVisible = ref(false)
const dialogTitle = ref('')
const submitLoading = ref(false)
const formRef = ref()

// 表单数据
const formData = reactive<FormData>({
  id: undefined,
  userName: '',
  password: '',
  phone: '',
  email: '',
  idCard: '',
  address: '',
  gender: 0,
  birthday: '',
  status: 1,
  userType: undefined,
  grade: '',
  roleIds: [],
  remark: ''
})

// 自定义校验：密码（仅新增时必填）
const validatePassword = (_rule: any, value: string, callback: (err?: Error) => void) => {
  if ((!formData.id || value) && !validNewPassword(value || '')) {
    callback(new Error(passwordHint))
  } else {
    callback()
  }
}

// 表单校验规则
const rules = {
  userName: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ validator: validatePassword, trigger: 'blur' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }],
  userType: [{ validator: (_rule: unknown, value: string | undefined, callback: (error?: Error) => void) => {
    callback(!formData.id && !value ? new Error('请选择用户类型') : undefined)
  }, trigger: 'change' }]
}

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

// 切换为非机构账号时清空机构选择
const onUserTypeChange = () => {
  if (formData.userType !== 'INSTITUTION') formData.tenantId = undefined
}

// 新增用户
const handleAdd = () => {
  dialogTitle.value = '新增用户'
  Object.assign(formData, {
    tenantId: undefined,
    tenantName: undefined,
    role: undefined,
    id: undefined,
    userName: '',
    password: '',
    phone: '',
    email: '',
    idCard: '',
    address: '',
    gender: 0,
    birthday: '',
    status: 1,
    userType: undefined,
    grade: '',
    roleIds: [],
    remark: ''
  })
  dialogVisible.value = true
}

// 编辑用户
const handleEdit = async (row: any) => {
  dialogTitle.value = '编辑用户'
  try {
    const res = await userDetail(row.id)
    const data = res.data
    Object.assign(formData, {
      id: data.id,
      userName: data.userName,
      password: '',
      phone: data.phone,
      email: data.email,
      idCard: data.idCard,
      address: data.address,
      gender: Number(data.gender ?? 0),
      birthday: data.birthday,
      status: Number(data.status),
      role: data.role ?? row.role,
      tenantId: data.tenantId,
      tenantName: data.tenantName ?? row.tenantName,
      userType: data.userType,
      grade: data.grade || '',
      roleIds: data.roleIds || [],
      remark: data.remark
    })
    dialogVisible.value = true
  } catch (error) {
    ElMessage.error('获取用户信息失败')
  }
}

// 删除用户
const handleDelete = (id: number) => {
  ElMessageBox.confirm('确认删除该用户吗？', '提示', { type: 'warning' })
      .then(async () => {
        await userDelete(id)
        ElMessage.success('删除成功')
        fetchData()
      })
      .catch(() => {})
}

// 重置密码
const handleResetPwd = (row: any) => {
  ElMessageBox.prompt('请输入新密码', '重置密码', {
    confirmButtonText: '确定',
    cancelButtonText: '取消',
    inputType: 'password',
    inputPlaceholder: '至少 12 个字符',
    inputValidator: value => validNewPassword(value || '') || passwordHint
  }).then(async ({ value }) => {
    await resetPassword(row.id, value)
    ElMessage.success('密码重置成功')
  }).catch(() => {})
}

// 提交表单
const submitForm = async () => {
  await formRef.value?.validate()
  submitLoading.value = true
  try {
    if (!formData.id && formData.userType === 'INSTITUTION' && !formData.tenantId) { ElMessage.warning('请选择机构'); return }
    const api = formData.id ? userUpdate : userAdd
    const { role: _role, tenantName: _tenantName, ...payload } = formData
    await api(formData.id ? { ...payload, userType: undefined, tenantId: undefined, roleIds: undefined, grade: undefined } : payload)
    ElMessage.success(formData.id ? '更新成功' : '新增成功')
    dialogVisible.value = false
    fetchData()
  } catch (error) {
    ElMessage.error('操作失败')
  } finally {
    submitLoading.value = false
  }
}

onMounted(() => {
  fetchData()
  fetchRoleList()
})
</script>

<style scoped lang="scss" src="./index.scss">.role-tabs { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 16px; }
.role-tabs :deep(.el-button + .el-button) { margin-left: 0; }
</style>