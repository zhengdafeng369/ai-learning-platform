/**
 * 学生新增 / 编辑弹窗的表单模块。
 *
 * 职责：学生表单状态与校验（身份证、手机号、邮箱、新密码强度）、身份证联动推断性别与生日，
 * 以及新增、修改、重置密码。删除由列表模块负责。
 * 依赖接口：@/api/student 的 studentDetail / studentAdd / studentUpdate / studentResetPassword。
 * 生命周期：无定时器与全局监听，不需要清理。
 */
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentAdd, studentDetail, studentResetPassword, studentUpdate, type StudentInfo } from '@/api/student'
import { validEmail as validateEmail, validIdCard as validateIdCard, validMobile as validatePhone, validNewPassword, passwordHint } from '@/utils/registration'

/**
 * 学生新增 / 编辑弹窗的表单状态，以及删除以外的账号操作。
 * @param deps isPlatform 判断是否平台管理员（决定是否必选机构）、loadInstitutions 拉机构选项、
 *   refresh 保存成功后的列表刷新回调。
 * @returns 弹窗状态、表单与提交方法（成员含义见各自声明处）。
 */
export function useStudentForm(deps: {
  isPlatform: () => boolean
  loadInstitutions: () => Promise<void>
  refresh: () => Promise<void>
}) {
  /** 弹窗是否可见。 */
  const dialogVisible = ref(false)
  /** 弹窗标题（新增 / 编辑）。 */
  const dialogTitle = ref('新增学生')
  /** 提交请求进行中，用于禁用按钮。 */
  const saving = ref(false)
  /** 学生表单：id 为 null 表示新增，status 1 启用 / 0 停用，gender 1 男 / 2 女 / 0 未设置。 */
  const formData = reactive({
    id: null as string | null, tenantId: undefined as string | number | undefined,
    userName: '', phone: '', email: '', password: '',
    gender: 0, idCard: '', birthday: '', address: '',
    grade: '', status: 1
  })

  /** 身份证输入完成时联动推导性别与生日，减少手工填写（仅在 18 位且校验通过时生效）。 */
  const handleIdCardInput = () => {
    const id = formData.idCard
    if (id.length === 18 && validateIdCard(id)) {
      formData.gender = parseInt(id.charAt(16)) % 2 === 1 ? 1 : 2
      formData.birthday = `${id.substring(6,10)}-${id.substring(10,12)}-${id.substring(12,14)}`
    }
  }

  /** 打开新增弹窗：清空表单并预取机构选项（平台管理员需要选机构）。 */
  const handleAdd = () => {
    void deps.loadInstitutions()
    formData.tenantId = undefined
    dialogTitle.value = '新增学生'
    Object.assign(formData, {
      id: null, userName: '', phone: '', email: '', password: '',
      gender: 0, idCard: '', birthday: '', address: '',
      grade: '', status: 1
    })
    dialogVisible.value = true
  }

  /**
   * 打开编辑弹窗：先取学生详情再回填（密码留空表示不修改）。
   * @param row 列表行，只用到其中的 id。
   * 副作用：发详情请求；失败时提示且不打开弹窗。
   */
  const handleEdit = async (row: StudentInfo) => {
    dialogTitle.value = '编辑学生'
    try {
      const res = await studentDetail(row.id)
      const d = res.data
      Object.assign(formData, {
        id: d.id,
        userName: d.userName,
        phone: d.phone,
        email: d.email || '',
        password: '',
        gender: Number(d.gender),
        idCard: d.idCard || '',
        birthday: d.birthday || '',
        address: d.address || '',
        grade: d.grade || '',
        status: Number(d.status)
      })
      dialogVisible.value = true
    } catch (error) {
      console.error(error)
      ElMessage.error('获取学生信息失败')
    }
  }

  /**
   * 提交表单：先做机构 / 姓名 / 身份证 / 手机 / 邮箱 / 密码校验，再按是否有 id 走修改或新增。
   * 副作用：发请求、提示结果、关闭弹窗并刷新列表；新增时固定提交 userType=INSTITUTION、role=STUDENT。
   */
  const handleSubmit = async () => {
    if (!formData.id && deps.isPlatform() && !formData.tenantId) { ElMessage.warning('请选择机构'); return }
    if (!formData.userName) { ElMessage.warning('请输入姓名'); return }
    if (!validateIdCard(formData.idCard)) { ElMessage.warning('身份证号格式不正确'); return }
    if (!formData.phone) { ElMessage.warning('请输入手机号'); return }
    if (!validatePhone(formData.phone)) { ElMessage.warning('手机号格式不正确'); return }
    if (formData.email && !validateEmail(formData.email)) { ElMessage.warning('邮箱格式不正确'); return }
    if (!formData.id && !formData.password) { ElMessage.warning('请输入密码'); return }
    if (!formData.id && !validNewPassword(formData.password)) { ElMessage.warning(passwordHint); return }

    saving.value = true
    try {
      const submitData: any = {
        id: formData.id || undefined, tenantId: formData.id ? undefined : formData.tenantId,
        userName: formData.userName,
        phone: formData.phone,
        email: formData.email || undefined,
        gender: formData.gender,
        idCard: formData.idCard,
        birthday: formData.birthday || undefined,
        address: formData.address || undefined,
        grade: formData.grade || undefined,
        status: formData.status,
        userType: 'INSTITUTION',
        role: 'STUDENT'
      }
      if (formData.id) {
        await studentUpdate(submitData)
        ElMessage.success('修改成功')
      } else {
        submitData.password = formData.password
        await studentAdd(submitData)
        ElMessage.success('新增成功')
      }
      dialogVisible.value = false
      // 刷新列表，保持在当前页
      await deps.refresh()
    } catch (error: any) {
      ElMessage.error(error?.message || '操作失败')
    } finally {
      saving.value = false
    }
  }

  /**
   * 重置学生密码：弹出密码输入框，按同一套强度规则校验后提交。
   * @param row 列表行，只用到其中的 id。
   * 副作用：发重置请求并提示结果；用户取消时静默返回。
   */
  const handleResetPassword = (row: StudentInfo) => {
    ElMessageBox.prompt('新密码', '重置密码', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      inputType: 'password',
      inputPlaceholder: '至少 12 个字符',
      inputValidator: value => validNewPassword(value || '') || passwordHint
    })
        .then(async ({ value }) => {
          await studentResetPassword(row.id, value || undefined)
          ElMessage.success('重置成功')
        })
        .catch(() => {})
  }

  return { dialogVisible, dialogTitle, saving, formData, handleIdCardInput, handleAdd, handleEdit, handleSubmit, handleResetPassword }
}
