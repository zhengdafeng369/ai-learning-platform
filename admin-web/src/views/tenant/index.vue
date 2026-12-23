<script setup lang="ts">
import { registrationSourceLabel } from '@/utils/registrationSource'
import { validMobile, validEmail, validNewPassword, passwordHint } from '@/utils/registration'
import TenantImport from './TenantImport.vue'
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { tenantPage, tenantAdd, tenantUpdate, tenantDelete, tenantDetail, setTenantStudentAccess, type TenantInfo } from '@/api/tenant'

import { platformBillingDefaults } from '@/api/billing'
import { changeInstitutionCooperation, cooperationNames, type CooperationMode } from '@/api/cooperation'
import { getStudentAccess } from '@/api/permissions'

const cooperationTarget = ref<TenantInfo>()
const cooperationOpen = ref(false)
const cooperationSaving = ref(false)
const cooperationForm = reactive({
  mode: '' as CooperationMode | '',
  terms: { studentMonthPrice: 0, discountPercent: 0, rebatePercent: 0 }
})

async function openCooperation(row: TenantInfo) {
  const defaults = row.cooperation ? null : (await platformBillingDefaults()).data.general
  cooperationTarget.value = row
  cooperationForm.mode = row.cooperation?.mode ?? ''
  cooperationForm.terms.studentMonthPrice = Number(row.cooperation?.studentMonthPrice ?? 0)
  cooperationForm.terms.discountPercent = Number(row.cooperation?.discountPercent ?? defaults?.discountPercent ?? 0)
  cooperationForm.terms.rebatePercent = Number(row.cooperation?.rebatePercent ?? defaults?.rebatePercent ?? 0)
  cooperationOpen.value = true
}

async function saveCooperation() {
  const row = cooperationTarget.value
  const mode = cooperationForm.mode
  if (!row || !mode || cooperationSaving.value) return
  cooperationSaving.value = true
  try {
    if (row.cooperation?.mode !== mode) {
      await ElMessageBox.confirm(
        `将「${row.tenantName}」设为${cooperationNames[mode]}？新申请将按新模式办理，已有会员到期日与待审核订单沿用原规则。`,
        '确认合作模式',
        { confirmButtonText: '确认切换', cancelButtonText: '取消' }
      )
    }
    await changeInstitutionCooperation(row.id, mode, cooperationForm.terms)
    cooperationOpen.value = false
    ElMessage.success('合作设置已保存')
    await fetchList()
  } catch { /* 取消或由请求层显示错误 */ }
  finally { cooperationSaving.value = false }
}

// ============ 学生端控制（B）：开启会批量打开该机构所有学生的 C，关闭会全部关闭 ============
const studentTarget = ref<TenantInfo>()
const studentOpen = ref(false)
const studentSaving = ref(false)
const studentEnabled = ref(false)
const studentGlobalEnabled = ref<boolean>()

function openStudentAccess(row: TenantInfo) {
  studentTarget.value = row
  studentEnabled.value = row.studentAccessEnabled === true
  studentGlobalEnabled.value = undefined
  studentOpen.value = true
  // 开启 B 依赖总开关 A，打开弹窗时读取一次以决定是否允许打开开关
  void getStudentAccess().then(res => { studentGlobalEnabled.value = res.data }).catch(() => {})
}

async function saveStudentAccess() {
  const row = studentTarget.value
  if (!row || studentSaving.value) return
  studentSaving.value = true
  try {
    const res = await setTenantStudentAccess(row.id, studentEnabled.value)
    row.studentAccessEnabled = res.data?.studentAccessEnabled ?? studentEnabled.value
    studentOpen.value = false
    ElMessage.success(studentEnabled.value ? '已允许该机构学生登录学生端' : '已关闭该机构学生端控制')
  } catch { /* 请求层显示错误 */ }
  finally { studentSaving.value = false }
}

// ============ 搜索 ============
const searchForm = reactive({
  tenantName: '',
  status: null as number | null
})

// ============ 表格 ============
const tableData = ref<TenantInfo[]>([])
const loading = ref(false)
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

// ============ 新增/编辑弹窗 ============
const dialogVisible = ref(false)
const importVisible = ref(false)
function imported() {
  pageNum.value = 1
  void fetchList()
}
const dialogTitle = ref('新增机构')
const dialogLoading = ref(false)

const formData = reactive({
  id: null as number | null,
  tenantName: '',
  tenantCode: '',
  contactName: '',
  contactPhone: '',
  contactEmail: '',
  address: '',
  adminUserName: '',
  adminPassword: '',
  packageId: 1
})

// ============ 查询 ============
const fetchList = async () => {
  loading.value = true
  try {
    const res = await tenantPage({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      tenantName: searchForm.tenantName || undefined,
      status: searchForm.status
    })
    tableData.value = res.data?.records || []
    total.value = res.data?.total || 0
  } catch (e) {
    console.error('查询失败', e)
  } finally {
    loading.value = false
  }
}

const handleSearch = () => {
  pageNum.value = 1
  fetchList()
}

const handleReset = () => {
  searchForm.tenantName = ''
  searchForm.status = null
  handleSearch()
}

// ============ 分页 ============
const handlePageChange = (page: number) => {
  pageNum.value = page
  fetchList()
}

const handleSizeChange = (size: number) => {
  pageSize.value = size
  pageNum.value = 1
  fetchList()
}

// ============ 新增/编辑 ============
const handleAdd = () => {
  dialogTitle.value = '新增机构'
  resetForm()
  dialogVisible.value = true
}

const handleEdit = async (row: any) => {
  dialogTitle.value = '编辑机构'
  try {
    const res = await tenantDetail(row.id)
    const data = res.data
    formData.id = data.id
    formData.tenantName = data.tenantName
    formData.tenantCode = data.tenantCode
    formData.contactName = data.contactName
    formData.contactPhone = data.contactPhone
    formData.contactEmail = data.contactEmail
    formData.address = data.address
    formData.packageId = data.packageId
    dialogVisible.value = true
  } catch (e) {
    console.error('获取详情失败', e)
  }
}

const handleSubmit = async () => {
  if (!formData.tenantName) {
    ElMessage.warning('请输入机构名称')
    return
  }
  if (!formData.contactPhone) {
    ElMessage.warning('请输入联系电话')
    return
  }

  if (!validMobile(formData.contactPhone)) { ElMessage.warning('请输入有效的 11 位手机号'); return }
  if (!validEmail(formData.contactEmail || '')) { ElMessage.warning('邮箱格式不正确'); return }
  if (!formData.id && !formData.contactName?.trim()) { ElMessage.warning('请输入机构联系人姓名'); return }
  if (!formData.id && !validNewPassword(formData.adminPassword)) { ElMessage.warning(passwordHint); return }
  dialogLoading.value = true
  try {
    if (formData.id) {
      await tenantUpdate({ ...formData })
      ElMessage.success('修改成功')
    } else {
      await tenantAdd({ ...formData })
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    fetchList()
  } catch (e: any) {
    console.error('提交失败', e)
    ElMessage.error(e?.message || '操作失败')
  } finally {
    dialogLoading.value = false
  }
}

// ============ 删除 ============
const handleDelete = (row: any) => {
  ElMessageBox.confirm(`确定删除机构「${row.tenantName}」吗？删除后不可恢复。`, '警告', {
    confirmButtonText: '确定删除',
    cancelButtonText: '取消',
    type: 'warning'
  }).then(async () => {
    try {
      await tenantDelete(row.id)
      ElMessage.success('删除成功')
      fetchList()
    } catch (e) {
      console.error('删除失败', e)
    }
  }).catch(() => {})
}

// ============ 状态标签 ============
const getStatusTag = (status: number | string) => {
  switch (status == null ? undefined : Number(status)) {
    case 1: return { text: '正常', type: 'success' }
    case 0: return { text: '已禁用', type: 'danger' }
    case 2: return { text: '已到期', type: 'warning' }
    default: return { text: '未知', type: 'info' }
  }
}

// ============ 重置表单 ============
const resetForm = () => {
  formData.id = null
  formData.tenantName = ''
  formData.tenantCode = ''
  formData.contactName = ''
  formData.contactPhone = ''
  formData.contactEmail = ''
  formData.address = ''
  formData.adminUserName = ''
  formData.adminPassword = ''
  formData.packageId = 1
}

onMounted(() => {
  fetchList()
})
</script>

<template>
  <div class="tenant-container">
    <!-- 搜索区 -->
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="机构名称">
          <el-input v-model="searchForm.tenantName" placeholder="请输入" clearable style="width: 200px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" placeholder="全部" clearable style="width: 120px">
            <el-option label="正常" :value="1" />
            <el-option label="已禁用" :value="0" />
            <el-option label="已到期" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 表格区 -->
    <el-card class="table-card">
      <div class="table-header">
        <span class="table-title">机构列表</span>
        <el-space wrap>
          <el-button @click="importVisible = true">批量导入机构</el-button>
          <el-button type="primary" @click="handleAdd">新增机构</el-button>
        </el-space>
      </div>

      <el-table :data="tableData" v-loading="loading" border stripe>
        <el-table-column prop="tenantName" label="机构名称" min-width="160" />
        <el-table-column label="注册来源" min-width="175">
          <template #default="{ row }">{{ registrationSourceLabel(row.registrationSource) }}</template>
        </el-table-column>
        <el-table-column prop="tenantCode" label="编码" min-width="140" />
        <el-table-column label="合作模式" min-width="115">
          <template #default="{ row }">
            <el-tag :type="row.cooperation?.mode === 'DEEP' ? 'success' : row.cooperation ? 'primary' : 'info'">
              {{ row.cooperation ? cooperationNames[row.cooperation.mode as CooperationMode] : '待确认' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="剩余学生月数" min-width="130">
          <template #default="{ row }">{{ row.cooperation?.studentMonths ?? 0 }}</template>
        </el-table-column>
        <el-table-column label="首单优惠 / 返点" min-width="155">
          <template #default="{ row }">
            <template v-if="row.cooperation?.inviteCode">
              减免 {{ row.cooperation.discountPercent }}% / 返 {{ row.cooperation.rebatePercent }}%
              <el-tag v-if="row.cooperation.mode === 'DEEP'" size="small" type="info">未启用</el-tag>
            </template>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="容量用量" min-width="190">
          <template #default="{ row }">
            <div>学生 {{ row.studentCount }} / {{ row.studentLimit ?? '不限' }}</div>
            <div>教师 {{ row.teacherCount }} / {{ row.teacherLimit ?? '不限' }}</div>
            <div>本月 AI {{ row.apiCallUsed }} / {{ row.apiCallLimit ?? '不限' }}</div>
            <div>原图 {{ row.storageUsed }} / {{ row.storageLimit ?? '不限' }} MB</div>
          </template>
        </el-table-column>
        <el-table-column prop="contactName" label="联系人" width="100" />
        <el-table-column prop="contactPhone" label="联系电话" width="120" />
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag :type="getStatusTag(row.status).type" size="small">
              {{ getStatusTag(row.status).text }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="160" />
        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="openStudentAccess(row)">学生端控制</el-button>
            <el-button type="primary" size="small" link @click="openCooperation(row).catch(() => {})">合作设置</el-button>
            <el-button type="primary" size="small" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button>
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

    <!-- 新增/编辑弹窗 -->
    <TenantImport v-model="importVisible" @imported="imported" />
    <el-dialog v-model="cooperationOpen" :title="`合作设置 · ${cooperationTarget?.tenantName || ''}`" width="min(94vw, 520px)">
      <el-form label-position="top" :disabled="cooperationSaving">
        <el-form-item label="合作模式" required>
          <el-select v-model="cooperationForm.mode" placeholder="请选择合作模式">
            <el-option label="深度合作" value="DEEP" />
            <el-option label="一般合作" value="GENERAL" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="cooperationForm.mode === 'DEEP'" label="采购单价（元 / 学生月）" required>
          <el-input-number v-model="cooperationForm.terms.studentMonthPrice" :min="0.01" :max="8333333.33" :precision="2" />
        </el-form-item>
        <template v-if="cooperationForm.mode === 'GENERAL'">
          <el-form-item label="首单减免比例（%）"><el-input-number v-model="cooperationForm.terms.discountPercent" :min="0" :max="99" :precision="0" /></el-form-item>
          <el-form-item label="首单返点比例（按实付金额 %）"><el-input-number v-model="cooperationForm.terms.rebatePercent" :min="0" :max="100" :precision="0" /></el-form-item>
        </template>
        <p v-if="cooperationTarget?.cooperation && cooperationForm.mode === 'GENERAL' && Number(cooperationTarget.cooperation.studentMonths) > 0">
          剩余学生月数会保留，切回深度合作后可继续使用。
        </p>
      </el-form>
      <template #footer>
        <el-button :disabled="cooperationSaving" @click="cooperationOpen = false">取消</el-button>
        <el-button type="primary" :loading="cooperationSaving"
          :disabled="!cooperationForm.mode || (cooperationForm.mode === 'DEEP' && !(cooperationForm.terms.studentMonthPrice > 0))"
          @click="saveCooperation">保存合作设置</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="studentOpen" :title="`学生端控制 · ${studentTarget?.tenantName || ''}`" width="min(94vw, 440px)">
      <el-space wrap>
        <el-switch aria-label="允许该机构学生登录学生端" v-model="studentEnabled"
          :disabled="studentSaving || (studentGlobalEnabled !== true && !studentEnabled)" />
        <span>{{ studentEnabled ? '允许该机构所有学生登录学生端' : '不允许该机构学生登录学生端' }}</span>
      </el-space>
      <el-alert v-if="studentGlobalEnabled === false" style="margin-top:12px" type="warning" :closable="false"
        title="学生端总开关（A）未开启，需先到「功能权限 → 学生端开放管理」开启总开关后才能开启机构学生端。" />
      <p style="margin-top:12px;color:#909399;font-size:12px;line-height:1.6">
        默认关闭。开启后该机构所有学生的「学生端登录」（C）将全部打开；关闭后全部关闭，之后如需单独开放请到「学生列表 → 学生端登录」开启。关闭学生端总开关（A）时本开关与所有学生开关也会被重置为关闭。
      </p>
      <template #footer>
        <el-button :disabled="studentSaving" @click="studentOpen = false">取消</el-button>
        <el-button type="primary" :loading="studentSaving" @click="saveStudentAccess">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="550px" :close-on-click-modal="false">
      <el-form :model="formData" label-width="100px">
        <el-form-item label="机构名称" required>
          <el-input v-model="formData.tenantName" placeholder="如：金水区某某辅导班" />
        </el-form-item>
        <el-form-item label="机构编码">
          <el-input v-model="formData.tenantCode" placeholder="不填自动生成" />
        </el-form-item>
        <el-form-item label="联系人">
          <el-input v-model="formData.contactName" placeholder="联系人姓名" />
        </el-form-item>
        <el-form-item label="联系电话" required>
          <el-input v-model="formData.contactPhone" placeholder="11位手机号" />
        </el-form-item>
        <el-form-item label="联系邮箱">
          <el-input v-model="formData.contactEmail" placeholder="选填" />
        </el-form-item>
        <el-form-item label="地址">
          <el-input v-model="formData.address" placeholder="选填" />
        </el-form-item>

        <!-- 新增时显示管理员账号 -->
        <template v-if="!formData.id">
          <el-divider content-position="left">管理员账号</el-divider>
          <el-form-item label="用户名">
            <el-input v-model="formData.adminUserName" placeholder="留空使用联系人姓名" />
          </el-form-item>
          <el-form-item label="密码">
            <el-input v-model="formData.adminPassword" placeholder="至少 12 个字符" autocomplete="new-password" type="password" show-password />
          </el-form-item>
        </template>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="dialogLoading" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.tenant-container {
  padding: 20px;
}

.search-card {
  margin-bottom: 16px;
}

.table-card {
  .table-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 16px;

    .table-title {
      font-size: 16px;
      font-weight: 600;
    }
  }
}
</style>