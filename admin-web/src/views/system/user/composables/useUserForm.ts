import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { validNewPassword, passwordHint } from '@/utils/registration'
import { resetPassword, userAdd, userDelete, userDetail, userUpdate } from '@/api/user'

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

/** 用户新增 / 编辑弹窗的表单状态与账号操作，列表刷新通过 refresh 回调交回页面。 */
export function useUserForm(refresh: () => Promise<void>) {
  const dialogVisible = ref(false)
  const dialogTitle = ref('')
  const submitLoading = ref(false)
  const formRef = ref()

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
          refresh()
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
      refresh()
    } catch (error) {
      ElMessage.error('操作失败')
    } finally {
      submitLoading.value = false
    }
  }

  return {
    dialogVisible, dialogTitle, submitLoading, formRef, formData, rules,
    onUserTypeChange, handleAdd, handleEdit, handleDelete, handleResetPwd, submitForm
  }
}
