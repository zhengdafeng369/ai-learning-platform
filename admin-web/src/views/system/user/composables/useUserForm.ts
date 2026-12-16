/**
 * 用户新增 / 编辑弹窗的表单模块。
 *
 * 职责：用户表单状态、校验规则（用户名、密码强度、用户类型）以及删除、重置密码等账号操作。
 * 依赖接口：@/api/user 的 userDetail / userAdd / userUpdate / userDelete / resetPassword。
 * 生命周期：无定时器与全局监听，不需要清理；列表刷新通过 refresh 回调交给页面。
 */
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { validNewPassword, passwordHint } from '@/utils/registration'
import { resetPassword, userAdd, userDelete, userDetail, userUpdate } from '@/api/user'

/** 用户表单字段：新增与编辑共用同一份结构，id 为空表示新增。 */
interface FormData {
  /** 用户 ID，undefined 表示新增。 */
  id: number | undefined
  /** 登录用户名，必填。 */
  userName: string
  /** 密码，新增时必填，编辑时留空表示不修改。 */
  password: string
  phone: string
  email: string
  /** 身份证号，用于实名信息展示。 */
  idCard: string
  address: string
  /** 性别：1 男、2 女、0 未设置。 */
  gender: number
  /** 生日，日期字符串，可为空。 */
  birthday: string
  /** 账号状态：1 启用、0 停用。 */
  status: number
  /** 所属机构 ID，仅机构账号需要。 */
  tenantId?: string | number
  /** 所属机构名称，仅用于回显，不随表单提交。 */
  tenantName?: string
  /** 角色编码，仅用于回显（提交时不带）。 */
  role?: string
  /** 用户类型（INSTITUTION / INDEPENDENT 等），新增时必填。 */
  userType: string | undefined
  /** 年级，学生账号才有意义。 */
  grade: string
  /** 关联的角色 ID 列表。 */
  roleIds: number[]
  remark: string
}

/**
 * 用户新增 / 编辑弹窗的表单状态与账号操作，列表刷新通过 refresh 回调交回页面。
 * 副作用：详情、新增、更新、删除、重置密码都会发请求并提示结果。
 * @param refresh 账号变更成功后的列表刷新回调。
 * @returns 弹窗状态、表单、校验规则与操作方法（成员含义见各自声明处）。
 */
export function useUserForm(refresh: () => Promise<void>) {
  /** 弹窗是否可见。 */
  const dialogVisible = ref(false)
  /** 弹窗标题（新增 / 编辑）。 */
  const dialogTitle = ref('')
  /** 提交请求进行中，用于禁用按钮。 */
  const submitLoading = ref(false)
  /** el-form 实例 ref，用于触发校验。 */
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
  /** el-form 校验规则：用户名必填、密码按强度校验（仅新增必填）、状态与用户类型必选。 */
  const rules = {
    userName: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
    password: [{ validator: validatePassword, trigger: 'blur' }],
    status: [{ required: true, message: '请选择状态', trigger: 'change' }],
    userType: [{ validator: (_rule: unknown, value: string | undefined, callback: (error?: Error) => void) => {
      callback(!formData.id && !value ? new Error('请选择用户类型') : undefined)
    }, trigger: 'change' }]
  }

  // 切换为非机构账号时清空机构选择
  /** 用户类型变更时联动：非机构账号清空已选机构，避免提交多余的 tenantId。 */
  const onUserTypeChange = () => {
    if (formData.userType !== 'INSTITUTION') formData.tenantId = undefined
  }

  // 新增用户
  /** 打开新增弹窗：重置全部字段后显示，不发请求。 */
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
  /**
   * 打开编辑弹窗：先取详情再回填表单（密码留空表示不修改）。
   * @param row 列表行，详情缺失的字段（role / tenantName）用行数据兜底。
   * 副作用：发详情请求；失败时提示且不打开弹窗。
   */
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
    } catch {
      ElMessage.error('获取用户信息失败')
    }
  }

  // 删除用户
  /**
   * 删除用户：二次确认后调用接口并刷新列表。
   * @param id 用户 ID。
   * 副作用：发删除请求、提示结果；用户取消时静默返回。
   */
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
  /**
   * 重置密码：弹出密码输入框，按同一套强度规则校验后提交。
   * @param row 列表行，只用其中的 id。
   * 副作用：发重置请求并提示结果；用户取消时静默返回。
   */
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
  /**
   * 提交表单：先走 el-form 校验，再按是否有 id 走新增 / 更新。
   * 副作用：发请求、提示结果、关闭弹窗并刷新列表；编辑时不提交 userType / tenantId / roleIds / grade。
   */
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
    } catch {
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
