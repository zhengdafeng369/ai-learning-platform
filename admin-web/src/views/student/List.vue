<script setup lang="ts">
import { registrationSourceLabel } from '@/utils/registrationSource'
import IndependentTeacherInvites from '@/components/IndependentTeacherInvites.vue'
import { validMobile as validatePhone, validEmail as validateEmail, validIdCard as validateIdCard, validNewPassword, passwordHint, schoolGrades, schoolStages } from '@/utils/registration'
import InstitutionAccountImport from '@/components/InstitutionAccountImport.vue'
import AppPagination from '@/components/AppPagination.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { computed, reactive, ref, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  assignStudentTeacher, studentAdd, studentDelete, studentDetail, studentPage,
  studentResetPassword, studentTeachers, studentUpdate, unassignStudentTeacher, type StudentInfo, type StudentTeacher
} from '@/api/student'
import { teacherPage, type TeacherInfo } from '@/api/teacher'
import { useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
import { getTenantListApi } from '@/api/user'

const userStore = useUserStore()
const teacherWorkspace = computed(() => (userStore.userInfo?.role || userStore.userInfo?.userType) === 'TEACHER')
const router = useRouter()
const permissions = usePermissionStore()
const canOpenStudentReport = computed(() => canManage.value || userStore.userInfo?.role === 'TEACHER')
const canOpenProfile = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/student'))
const canOpenParentReport = computed(() => canOpenStudentReport.value && !permissions.effective.hiddenPages.includes('/report/parent'))
const isPlatform = () => userStore.userInfo?.role === 'SUPER_ADMIN'
const canOpenGradingRecords = computed(() => isPlatform() && !permissions.effective.hiddenPages.includes('/exam/record'))
const institutions = ref<{ id: string | number; tenantName: string }[]>([])
async function loadInstitutions() {
  if (isPlatform()) institutions.value = (await getTenantListApi()).data || []
}
const canManage = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))
const assignmentStudent = ref<StudentInfo>()
const assignmentsVisible = ref(false)
const assignedTeachers = ref<StudentTeacher[]>([])
const teacherOptions = ref<TeacherInfo[]>([])
const teacherId = ref<string>()
const loadingAssignments = ref(false)
const searchingTeachers = ref(false)
let searchGeneration = 0

async function searchTeachers(query: string) {
  const generation = ++searchGeneration
  searchingTeachers.value = true
  try {
    const { data } = await teacherPage({ userName: query || undefined, status: 1, pageNum: 1, pageSize: 20 })
    if (generation === searchGeneration) teacherOptions.value = data.records.filter(
      teacher => !assignedTeachers.value.some(t => t.directlyAssigned && t.id === String(teacher.id))
    )
  } catch {
    if (generation === searchGeneration) teacherOptions.value = []
  } finally {
    if (generation === searchGeneration) searchingTeachers.value = false
  }
}

async function openAssignments(row: StudentInfo) {
  assignmentStudent.value = row
  teacherId.value = undefined
  teacherOptions.value = []
  assignedTeachers.value = []
  assignmentsVisible.value = true
  loadingAssignments.value = true
  try {
    assignedTeachers.value = (await studentTeachers(row.id)).data
    await searchTeachers('')
  } catch {
    assignmentsVisible.value = false
  } finally {
    loadingAssignments.value = false
  }
}

async function saveAssignment(remove?: StudentTeacher) {
  const student = assignmentStudent.value
  const selected = teacherId.value
  if (!student || (!remove && selected === undefined)) return
  loadingAssignments.value = true
  try {
    if (remove) await unassignStudentTeacher(student.id, remove.id)
    else if (selected !== undefined) await assignStudentTeacher(student.id, selected)
    assignedTeachers.value = (await studentTeachers(student.id)).data
    teacherId.value = undefined
    await searchTeachers('')
    ElMessage.success(remove ? '已解除直接分配' : '已分配教师')
  } catch {
    // Request layer displays API errors.
  } finally {
    loadingAssignments.value = false
  }
}

const loading = ref(false)
const studentList = ref<StudentInfo[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const searchForm = reactive({ userName: '', phone: '', idCard: '', grade: '', status: null as number | null })
const gradeOptions = schoolGrades

const dialogVisible = ref(false)
const dialogTitle = ref('新增学生')
const saving = ref(false)
const formData = reactive({
  id: null as string | null, tenantId: undefined as string | number | undefined,
  userName: '', phone: '', email: '', password: '',
  gender: 0, idCard: '', birthday: '', address: '',
  grade: '', status: 1
})

const detailVisible = ref(false)
const detailData = ref<StudentInfo | null>(null)
const importVisible = ref(false)
const institutionName = computed(() => userStore.userInfo?.tenantName || '当前登录机构')
async function openImport() {
  try { await loadInstitutions(); importVisible.value = true }
  catch { /* 请求层显示错误 */ }
}
function imported() {
  pageNum.value = 1
  void fetchList()
}


const handleIdCardInput = () => {
  const id = formData.idCard
  if (id.length === 18 && validateIdCard(id)) {
    formData.gender = parseInt(id.charAt(16)) % 2 === 1 ? 1 : 2
    formData.birthday = `${id.substring(6,10)}-${id.substring(10,12)}-${id.substring(12,14)}`
  }
}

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

const handleAdd = () => {
  void loadInstitutions()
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
  if (!formData.id && isPlatform() && !formData.tenantId) { ElMessage.warning('请选择机构'); return }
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
    await fetchList()
  } catch (error: any) {
    ElMessage.error(error?.message || '操作失败')
  } finally {
    saving.value = false
  }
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

const handleDetail = async (row: StudentInfo) => {
  try {
    const res = await studentDetail(row.id)
    detailData.value = res.data
    detailVisible.value = true
  } catch (error) {
    console.error(error)
    ElMessage.error('获取详情失败')
  }
}

const getStatusTag = (s: number | string) => {
  return Number(s) === 1
      ? { text: '正常', type: 'success' as const }
      : { text: '已禁用', type: 'danger' as const }
}

const getGenderLabel = (g: number | string) => {
  const v = Number(g)
  if (v === 1) return '男'
  if (v === 2) return '女'
  return '未知'
}

const maskIdCard = (id: string) => {
  return id ? id.substring(0, 4) + '**********' + id.substring(14) : '-'
}

const formatDate = (date: string) => {
  if (!date) return '-'
  return date.replace('T', ' ').substring(0, 16)
}

onMounted(() => fetchList())
</script>

<template>
  <div class="student-list responsive-admin-list" :class="{ 'role-workspace': teacherWorkspace }">
    <IndependentTeacherInvites v-if="userStore.userInfo?.userType === 'INDEPENDENT_TEACHER'" teacher />
    <WorkspacePageHeader v-if="teacherWorkspace" title="我的学生" description="查找学生并查看个人详情与学习报告。" />
    <el-card class="search-card" :class="{ 'workspace-filters': teacherWorkspace }" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <el-form :model="searchForm" class="filters" inline>
        <el-form-item label="姓名">
          <el-input v-model="searchForm.userName" clearable style="width:130px" placeholder="请输入" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="searchForm.phone" clearable style="width:130px" placeholder="请输入" />
        </el-form-item>
        <el-form-item v-if="canManage" label="身份证号">
          <el-input v-model="searchForm.idCard" clearable style="width:160px" placeholder="请输入" />
        </el-form-item>
        <el-form-item label="年级">
          <el-select v-model="searchForm.grade" clearable style="width:100px" placeholder="请选择">
            <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" clearable style="width:100px" placeholder="请选择">
            <el-option label="正常" :value="1" />
            <el-option label="已禁用" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card class="roster-card" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <div class="table-header">
        <h2 v-if="teacherWorkspace" class="table-title">学生名单</h2>
        <span v-if="teacherWorkspace" class="roster-count">共 {{ total }} 人</span>
        <span v-else class="table-title">学生列表（共 {{ total }} 人）</span>
        <div v-if="canManage">
          <el-button @click="openImport">批量导入学生</el-button>
          <el-button type="primary" @click="handleAdd">新增学生</el-button>
        </div>
      </div>

      <el-table
          :data="studentList"
          v-loading="loading"
          border
          stripe
          style="width:100%"
      >
        <el-table-column prop="userName" label="姓名" min-width="100" align="center" />
        <el-table-column label="性别" width="55" align="center">
          <template #default="{ row }">{{ getGenderLabel(row.gender) }}</template>
        </el-table-column>
        <el-table-column v-if="canManage" label="身份证号" width="155" align="center">
          <template #default="{ row }">{{ maskIdCard(row.idCard) }}</template>
        </el-table-column>
        <el-table-column prop="phone" label="手机号" width="120" align="center" />
        <el-table-column label="注册来源" min-width="175">
          <template #default="{ row }">{{ registrationSourceLabel(row.registrationSource) }}</template>
        </el-table-column>
        <el-table-column prop="grade" label="年级" width="70" align="center" />
        <el-table-column label="状态" width="80" align="center">
          <template #default="{ row }">
            <el-tag :type="getStatusTag(row.status).type" size="small">
              {{ getStatusTag(row.status).text }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="加入时间" width="150" align="center">
          <template #default="{ row }">{{ formatDate(row.joinTime) }}</template>
        </el-table-column>
        <el-table-column class-name="table-action-column" label="操作" :width="canOpenGradingRecords ? 350 : canManage ? 286 : (canOpenProfile || canOpenParentReport) ? 200 : 80" fixed="right" align="center">
          <template #default="{ row }">
            <div class="table-row-actions">
              <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
              <el-button v-if="canOpenGradingRecords" type="primary" size="small" link
                         @click="router.push({ name: 'ExamRecord', query: { studentId: String(row.id), from: 'student-list' } })">批改记录</el-button>
              <el-button v-if="canOpenProfile" type="primary" size="small" link
                         @click="router.push({ name: 'ReportStudent', query: { studentId: String(row.id) } })">学生侧写</el-button>
              <el-button v-if="canOpenParentReport" type="primary" size="small" link
                         @click="router.push({ name: 'ReportParent', query: { studentId: String(row.id) } })">家长报告</el-button>
              <el-button v-if="canManage" type="primary" size="small" link @click="openAssignments(row)">教师</el-button>
              <el-button type="primary" size="small" v-if="canManage" link @click="handleEdit(row)">编辑</el-button>
              <el-button type="warning" size="small" v-if="canManage" link @click="handleResetPassword(row)">密码</el-button>
              <el-button type="danger" size="small" v-if="canManage" link @click="handleDelete(row)">删除</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <!-- 优化后的分页组件 -->
      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
      />
    </el-card>

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="580px" destroy-on-close>
      <el-form :model="formData" label-width="80px">
        <el-form-item v-if="isPlatform() && !formData.id" label="所属机构" required>
          <el-select v-model="formData.tenantId" filterable style="width:100%">
            <el-option v-for="org in institutions" :key="org.id" :label="org.tenantName" :value="org.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-else-if="!isPlatform() && !formData.id" label="所属机构">{{ institutionName }}</el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="姓名" required>
              <el-input v-model="formData.userName" maxlength="50" placeholder="请输入姓名" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="性别">
              <el-radio-group v-model="formData.gender">
                <el-radio :value="1">男</el-radio>
                <el-radio :value="2">女</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="身份证号">
              <el-input v-model="formData.idCard" maxlength="18" placeholder="请输入" @input="handleIdCardInput" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="出生日期">
              <el-input v-model="formData.birthday" readonly placeholder="自动识别" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="手机号" required>
              <el-input v-model="formData.phone" maxlength="11" placeholder="请输入" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱">
              <el-input v-model="formData.email" placeholder="请输入" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="年级">
              <el-select v-model="formData.grade" style="width:100%" placeholder="请选择">
                <el-option-group v-for="item in schoolStages" :key="item.stage" :label="item.stage">
                  <el-option v-for="g in item.grades" :key="g" :label="g" :value="g" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item v-if="!formData.id" label="密码" required>
              <el-input v-model="formData.password" type="password" show-password autocomplete="new-password" placeholder="至少 12 个字符" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="地址">
          <el-input v-model="formData.address" placeholder="请输入" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="formData.status" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="学生详情" width="min(520px, 94vw)" destroy-on-close>
      <el-descriptions v-if="detailData" :column="2" border>
        <el-descriptions-item label="姓名">{{ detailData.userName }}</el-descriptions-item>
        <el-descriptions-item label="性别">{{ getGenderLabel(detailData.gender) }}</el-descriptions-item>
        <el-descriptions-item v-if="canManage" label="身份证号">{{ detailData.idCard || '-' }}</el-descriptions-item>
        <el-descriptions-item v-if="canManage" label="出生日期">{{ detailData.birthday || '-' }}</el-descriptions-item>
        <el-descriptions-item label="手机号">{{ detailData.phone }}</el-descriptions-item>
        <el-descriptions-item label="注册来源">{{ registrationSourceLabel(detailData.registrationSource) }}</el-descriptions-item>
        <el-descriptions-item label="邮箱">{{ detailData.email || '-' }}</el-descriptions-item>
        <el-descriptions-item label="年级">{{ detailData.grade || '-' }}</el-descriptions-item>
        <el-descriptions-item v-if="canManage" label="地址">{{ detailData.address || '-' }}</el-descriptions-item>
        <el-descriptions-item label="加入时间">{{ formatDate(detailData.joinTime) }}</el-descriptions-item>
        <el-descriptions-item label="最后登录">{{ formatDate(detailData.lastLoginTime) }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="assignmentsVisible" :title="`分配教师 · ${assignmentStudent?.userName || ''}`" width="480px">
      <div v-loading="loadingAssignments">
        <el-space wrap>
          <el-select v-model="teacherId" filterable remote :remote-method="searchTeachers"
                     :loading="searchingTeachers" placeholder="按姓名搜索教师" style="width: 240px">
            <el-option v-for="teacher in teacherOptions" :key="teacher.id" :label="teacher.userName" :value="teacher.id" />
          </el-select>
          <el-button type="primary" :disabled="teacherId === undefined || loadingAssignments" @click="saveAssignment()">分配</el-button>
        </el-space>
        <el-table :data="assignedTeachers" empty-text="暂无关联教师">
          <el-table-column prop="name" label="教师" />
          <el-table-column label="操作">
            <template #default="{ row }">
              <el-button v-if="row.directlyAssigned" type="danger" link :disabled="loadingAssignments" @click="saveAssignment(row)">解除分配</el-button>
              <span v-else>已有教学关系</span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-dialog>

    <InstitutionAccountImport v-model="importVisible" kind="student" :grades="gradeOptions"
      :platform="isPlatform()" :institutions="institutions" :institution-name="institutionName" @imported="imported" />
  </div>
</template>

<style scoped lang="scss" src="./List.scss"></style>