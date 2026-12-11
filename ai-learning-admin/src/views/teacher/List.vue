
<script setup lang="ts">
import { registrationSourceLabel } from '@/utils/registrationSource'
import { validMobile as validatePhone, validEmail as validateEmail, validIdCard as validateIdCard, validNewPassword, passwordHint, schoolSubjects } from '@/utils/registration'
import InstitutionAccountImport from '@/components/InstitutionAccountImport.vue'
import AppPagination from '@/components/AppPagination.vue'
import { computed, reactive, ref, onActivated, onDeactivated } from 'vue'
import { useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
import { getTenantListApi } from '@/api/user'
import { ElMessage, ElMessageBox } from 'element-plus'
import { teacherPage, teacherFilterOptions, teacherAdd, teacherUpdate, teacherDelete, teacherDetail, teacherResetPassword, type TeacherInfo, type TeacherFilterOption } from '@/api/teacher'

const user = useUserStore()
const router = useRouter()
const permissions = usePermissionStore()
const canViewRecords = computed(() => !permissions.effective.hiddenPages.includes('/course/record'))
const isPlatform = () => user.userInfo?.role === 'SUPER_ADMIN'
const institutions = ref<{ id: string | number; tenantName: string }[]>([])
async function loadInstitutions() {
  if (isPlatform()) institutions.value = (await getTenantListApi()).data || []
}
const loading = ref(false)
const teacherList = ref<TeacherInfo[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const searchForm = reactive({ teacherId: '', subject: '', status: null as number | null })
const teacherFilters = ref<TeacherFilterOption[]>([])
const teacherChoices = computed(() => [...new Map(teacherFilters.value.map(row => [row.id, row])).values()])
const subjects = computed(() => [...new Set(teacherFilters.value.flatMap(row => row.subject ? [row.subject] : []))]
  .sort((first, second) => first.localeCompare(second, 'zh-CN')))

async function loadFilters() {
  try { teacherFilters.value = (await teacherFilterOptions()).data || [] }
  catch { teacherFilters.value = [] }
}

const importVisible = ref(false)
const institutionName = computed(() => user.userInfo?.tenantName || '当前登录机构')
async function openImport() {
  try { await loadInstitutions(); importVisible.value = true }
  catch { /* Request errors are shown by the API client. */ }
}
function imported() {
  pageNum.value = 1
  void fetchList()
  void loadFilters()
}

const dialogVisible = ref(false)
const dialogTitle = ref('新增教师')
const saving = ref(false)
const formData = reactive({
  id: null as string | null, tenantId: undefined as string | number | undefined,
  userName: '', phone: '', email: '', password: '',
  gender: 0, idCard: '', birthday: '', address: '',
  subject: '', baseSalary: '0', status: 1
})

const detailVisible = ref(false)
const detailData = ref<TeacherInfo | null>(null)


const isFutureBirthday = (date: Date) => date.getTime() > Date.now()

const handleIdCardInput = () => {
  const idCard = formData.idCard
  if (idCard.length === 18 && validateIdCard(idCard)) {
    formData.gender = parseInt(idCard.charAt(16)) % 2 === 1 ? 1 : 2
    formData.birthday = `${idCard.substring(6, 10)}-${idCard.substring(10, 12)}-${idCard.substring(12, 14)}`
  }
}

let listRequest = 0
const fetchList = async (background = false) => {
  const request = ++listRequest
  if (!background) loading.value = true
  try {
    const res = await teacherPage({
      pageNum: pageNum.value, pageSize: pageSize.value,
      teacherId: searchForm.teacherId || undefined,
      subject: searchForm.subject || undefined, status: searchForm.status
    })
    if (request !== listRequest) return
    teacherList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0
  } catch { /* 请求层显示错误 */ }
  finally { if (request === listRequest) loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { teacherId: '', subject: '', status: null }); handleSearch() }

const handlePageChange = (page: number) => { pageNum.value = page; fetchList() }
const handleSizeChange = (size: number) => { pageSize.value = size; pageNum.value = 1; fetchList() }

const handleAdd = () => {
  void loadInstitutions()
  dialogTitle.value = '新增教师'
  Object.assign(formData, {
    id: null, tenantId: undefined, userName: '', phone: '', email: '', password: '',
    gender: 0, idCard: '', birthday: '', address: '',
    subject: '', baseSalary: '0', status: 1
  })
  dialogVisible.value = true
}

const handleEdit = async (row: TeacherInfo) => {
  dialogTitle.value = '编辑教师'
  try {
    const res = await teacherDetail(row.id)
    const d = res.data
    Object.assign(formData, {
      id: d.id, userName: d.userName, phone: d.phone, email: d.email || '', password: '',
      gender: Number(d.gender), idCard: d.idCard || '', birthday: d.birthday || '',
      address: d.address || '', subject: d.subject || '',
      baseSalary: String(d.baseSalary ?? 0), status: Number(d.status)
    })
    dialogVisible.value = true
  } catch (e) { console.error('获取详情失败', e) }
}

const validBaseSalary = computed(() => /^[0-9]{1,10}$/.test(formData.baseSalary)
  && Number(formData.baseSalary) <= 2147483647)

function guardSalaryInput(event: InputEvent) {
  if (event.data && !/^[0-9]+$/.test(event.data)) event.preventDefault()
}

function guardSalaryPaste(event: ClipboardEvent) {
  const pasted = event.clipboardData?.getData('text')
  if (pasted && !/^[0-9]+$/.test(pasted)) event.preventDefault()
}

const handleSubmit = async () => {
  if (!validBaseSalary.value) { ElMessage.warning('基本工资请输入非负整数，单位为元'); return }
  if (!formData.id && isPlatform() && !formData.tenantId) { ElMessage.warning('请选择机构'); return }
  if (!formData.userName) { ElMessage.warning('请输入姓名'); return }
  if (!formData.phone) { ElMessage.warning('请输入手机号'); return }
  if (!validatePhone(formData.phone)) { ElMessage.warning('手机号格式不正确'); return }
  if (formData.email && !validateEmail(formData.email)) { ElMessage.warning('邮箱格式不正确'); return }
  if (formData.idCard && !validateIdCard(formData.idCard)) { ElMessage.warning('身份证号格式不正确'); return }
  if (!formData.id && !formData.subject) { ElMessage.warning('请选择任教科目'); return }
  if (!formData.id && !formData.password) { ElMessage.warning('请输入密码'); return }
  if (!formData.id && !validNewPassword(formData.password)) { ElMessage.warning(passwordHint); return }

  saving.value = true
  try {
    const submitData = {
      id: formData.id || undefined, tenantId: formData.id ? undefined : formData.tenantId,
      userName: formData.userName, phone: formData.phone, email: formData.email,
      gender: formData.gender, idCard: formData.idCard, birthday: formData.birthday,
      address: formData.address, status: formData.status,
      userType: 'INSTITUTION', role: 'TEACHER',
      teacherInfo: { subject: formData.subject, baseSalary: Number(formData.baseSalary) }
    }
    if (formData.id) {
      await teacherUpdate(submitData)
      ElMessage.success('修改成功')
    } else {
      (submitData as any).password = formData.password
      await teacherAdd(submitData)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false; fetchList(); void loadFilters()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') } finally { saving.value = false }
}

const handleDelete = (row: TeacherInfo) => {
  ElMessageBox.confirm(`删除后，「${row.userName}」将无法登录，教师列表仍会保留此记录。`, '删除教师', { type: 'warning' })
      .then(async () => { await teacherDelete(row.id); ElMessage.success('删除成功'); fetchList() }).catch(() => {})
}

const handleResetPassword = (row: TeacherInfo) => {
  ElMessageBox.prompt('请输入新密码', '重置密码', { confirmButtonText: '确定', inputType: 'password', inputPlaceholder: '至少 12 个字符', inputValidator: value => validNewPassword(value || '') || passwordHint })
      .then(async ({ value }) => { await teacherResetPassword(row.id, value || undefined); ElMessage.success('重置成功') }).catch(() => {})
}

const detailId = ref<string>()
let detailRequest = 0
async function refreshDetail() {
  const id = detailId.value
  if (!id) return
  const request = ++detailRequest
  try {
    const { data } = await teacherDetail(id)
    if (request === detailRequest && detailVisible.value) detailData.value = data
  } catch { /* 请求层显示错误 */ }
}
const handleDetail = (row: TeacherInfo) => {
  detailId.value = String(row.id)
  detailData.value = null
  detailVisible.value = true
  void refreshDetail()
}

const getStatusTag = (status: number | string) => {
  if (Number(status) === 1) return { text: '正常', type: 'success' as const }
  if (Number(status) === 2) return { text: '已删除', type: 'info' as const }
  return { text: '已禁用', type: 'danger' as const }
}
const getGenderLabel = (g: number | string) => { const v = Number(g); if (v === 1) return '男'; if (v === 2) return '女'; return '未知' }
const maskIdCard = (id: string) => id ? id.substring(0, 4) + '**********' + id.substring(14) : '-'

let refreshTimer: number | undefined
function refreshVisibleData() {
  if (document.hidden) return
  if (!loading.value) void fetchList(true)
  if (detailVisible.value) void refreshDetail()
}
onActivated(() => {
  void fetchList()
  void loadFilters()
  window.addEventListener('focus', refreshVisibleData)
  refreshTimer = window.setInterval(refreshVisibleData, 15000)
})
onDeactivated(() => {
  window.clearInterval(refreshTimer)
  window.removeEventListener('focus', refreshVisibleData)
  listRequest++
  detailRequest++
})
</script>

<template>
  <div class="teacher-container responsive-admin-list">
    <el-card class="search-card">
      <el-form :model="searchForm" class="filters" inline>
        <el-form-item label="姓名">
          <el-select v-model="searchForm.teacherId" filterable clearable placeholder="全部教师" style="width: 200px">
            <el-option v-for="teacher in teacherChoices" :key="teacher.id" :value="teacher.id"
                       :label="isPlatform() && teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="科目">
          <el-select v-model="searchForm.subject" filterable clearable placeholder="全部科目" style="width: 140px">
            <el-option v-for="subject in subjects" :key="subject" :label="subject" :value="subject" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" clearable placeholder="全部状态" style="width: 125px">
            <el-option label="正常" :value="1" /><el-option label="已禁用" :value="0" /><el-option label="已删除" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card>
      <div class="table-header">
        <span class="table-title">教师列表（共 {{ total }} 人）</span>
        <el-space wrap><el-button @click="openImport">批量导入教师</el-button><el-button type="primary" @click="handleAdd">新增教师</el-button></el-space>
      </div>
      <el-table :data="teacherList" v-loading="loading" border stripe>
        <el-table-column prop="userName" label="姓名" min-width="100" />
        <el-table-column label="注册来源" min-width="175">
          <template #default="{ row }">{{ registrationSourceLabel(row.registrationSource) }}</template>
        </el-table-column>
        <el-table-column label="性别" width="55"><template #default="{row}">{{ getGenderLabel(row.gender) }}</template></el-table-column>
        <el-table-column label="身份证号" width="155"><template #default="{row}">{{ maskIdCard(row.idCard) }}</template></el-table-column>
        <el-table-column prop="email" label="邮箱" min-width="180" />
        <el-table-column prop="subject" label="科目" min-width="90" />
        <el-table-column prop="studentCount" label="学生人数" width="95" />
        <el-table-column prop="totalLessons" label="累计上课次数" width="120" />
        <el-table-column prop="monthlyLessons" label="本月上课次数" width="120" />
        <el-table-column label="状态" width="70"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column prop="joinTime" label="入职" width="100" />
        <el-table-column class-name="table-action-column" label="操作" width="214" fixed="right">
          <template #default="{row}">
            <div class="table-row-actions">
              <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
              <el-button v-if="canViewRecords" type="primary" size="small" link
                         @click="router.push({ name: 'CourseRecord', query: { teacherId: String(row.id), from: 'teacher-list' } })">上课记录</el-button>
              <el-button type="primary" size="small" link v-if="Number(row.status) !== 2" @click="handleEdit(row)">编辑</el-button>
              <el-button type="warning" size="small" link v-if="Number(row.status) !== 2" @click="handleResetPassword(row)">密码</el-button>
              <el-button type="danger" size="small" link v-if="Number(row.status) !== 2" @click="handleDelete(row)">删除</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          @current-change="handlePageChange"
          @size-change="handleSizeChange"
      />
    </el-card>

    <InstitutionAccountImport v-model="importVisible" kind="teacher" :platform="isPlatform()" :institutions="institutions"
      :institution-name="institutionName" @imported="imported" />
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="580px">
      <el-form :model="formData" label-width="80px">
        <el-form-item v-if="isPlatform() && !formData.id" label="所属机构" required>
          <el-select v-model="formData.tenantId" filterable style="width:100%">
            <el-option v-for="org in institutions" :key="org.id" :label="org.tenantName" :value="org.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-else-if="!isPlatform() && !formData.id" label="所属机构">{{ institutionName }}</el-form-item>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="姓名" required><el-input v-model="formData.userName" maxlength="50" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="性别"><el-radio-group v-model="formData.gender"><el-radio :value="1">男</el-radio><el-radio :value="2">女</el-radio></el-radio-group></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="身份证号"><el-input v-model="formData.idCard" maxlength="18" @input="handleIdCardInput" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="出生日期"><el-date-picker v-model="formData.birthday" type="date" value-format="YYYY-MM-DD" :disabled-date="isFutureBirthday" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="手机号" required><el-input v-model="formData.phone" maxlength="11" inputmode="tel" autocomplete="section-newteacher tel-national" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="邮箱"><el-input v-model="formData.email" type="email" autocomplete="section-newteacher email" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="科目" :required="!formData.id">
            <el-select v-model="formData.subject" filterable placeholder="选择任教科目">
              <el-option v-for="subject in schoolSubjects" :key="subject" :label="subject" :value="subject" />
            </el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item v-if="!formData.id" label="密码" required><el-input v-model="formData.password" type="password" show-password autocomplete="new-password" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="地址"><el-input v-model="formData.address" /></el-form-item>
        <el-form-item label="基本工资" :error="validBaseSalary ? '' : '请输入非负整数'">
          <el-input v-model="formData.baseSalary" inputmode="numeric" maxlength="10" placeholder="请输入金额"
                    @beforeinput="guardSalaryInput" @paste="guardSalaryPaste">
            <template #append>元</template>
          </el-input>
        </el-form-item>
        <el-form-item label="状态"><el-switch v-model="formData.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button></template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="教师详情" width="500px">
      <el-descriptions v-if="detailData" :column="2" border>
        <el-descriptions-item label="姓名">{{ detailData.userName }}</el-descriptions-item>
        <el-descriptions-item label="性别">{{ getGenderLabel(detailData.gender) }}</el-descriptions-item>
        <el-descriptions-item label="身份证号">{{ detailData.idCard || '-' }}</el-descriptions-item>
        <el-descriptions-item label="出生日期">{{ detailData.birthday || '-' }}</el-descriptions-item>
        <el-descriptions-item label="手机号">{{ detailData.phone }}</el-descriptions-item>
        <el-descriptions-item label="注册来源">{{ registrationSourceLabel(detailData.registrationSource) }}</el-descriptions-item>
        <el-descriptions-item label="邮箱">{{ detailData.email || '-' }}</el-descriptions-item>
        <el-descriptions-item label="地址">{{ detailData.address || '-' }}</el-descriptions-item>
        <el-descriptions-item label="科目">{{ detailData.subject || '-' }}</el-descriptions-item>
        <el-descriptions-item label="学生人数">{{ detailData.studentCount ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="累计上课次数">{{ detailData.totalLessons ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="本月上课次数">{{ detailData.monthlyLessons ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="基本工资（元）">{{ detailData.baseSalary ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="入职时间">{{ detailData.joinTime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="最后登录">{{ detailData.lastLoginTime || '-' }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button v-if="detailData && Number(detailData.status) !== 2" type="primary"
          @click="detailVisible = false; handleEdit(detailData)">编辑资料</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.teacher-container { padding:var(--admin-list-padding, 20px); max-width:1500px; .search-card{margin-bottom:16px} .table-header{display:flex;justify-content:space-between;align-items:center;margin-bottom:16px;.table-title{font-size:16px;font-weight:600}} }
</style>
