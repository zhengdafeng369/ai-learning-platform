import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentAdd, studentDetail, studentResetPassword, studentUpdate, type StudentInfo } from '@/api/student'
import { validEmail as validateEmail, validIdCard as validateIdCard, validMobile as validatePhone, validNewPassword, passwordHint } from '@/utils/registration'

/** 学生新增 / 编辑弹窗的表单状态，以及删除以外的账号操作。 */
export function useStudentForm(deps: {
  isPlatform: () => boolean
  loadInstitutions: () => Promise<void>
  refresh: () => Promise<void>
}) {
  const dialogVisible = ref(false)
  const dialogTitle = ref('新增学生')
  const saving = ref(false)
  const formData = reactive({
    id: null as string | null, tenantId: undefined as string | number | undefined,
    userName: '', phone: '', email: '', password: '',
    gender: 0, idCard: '', birthday: '', address: '',
    grade: '', status: 1
  })

  const handleIdCardInput = () => {
    const id = formData.idCard
    if (id.length === 18 && validateIdCard(id)) {
      formData.gender = parseInt(id.charAt(16)) % 2 === 1 ? 1 : 2
      formData.birthday = `${id.substring(6,10)}-${id.substring(10,12)}-${id.substring(12,14)}`
    }
  }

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
