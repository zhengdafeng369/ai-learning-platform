<script setup lang="ts">
import { registrationSourceLabel } from '@/utils/registrationSource'
import IndependentTeacherInvites from '@/components/IndependentTeacherInvites.vue'
import { schoolStages } from '@/utils/registration'
import InstitutionAccountImport from '@/components/InstitutionAccountImport.vue'
import AppPagination from '@/components/AppPagination.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import StudentDetailDialog from './components/StudentDetailDialog.vue'
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { setStudentAccess, studentDetail, type StudentInfo } from '@/api/student'
import { getStudentAccess } from '@/api/permissions'
import { useRouter } from 'vue-router'
import { formatDate, getGenderLabel, getStatusTag, maskIdCard } from './composables/studentDisplay'
import { useStudentList } from './composables/useStudentList'
import { useStudentForm } from './composables/useStudentForm'
import { useStudentAssignments } from './composables/useStudentAssignments'

const router = useRouter()
const {
  userStore, teacherWorkspace, canManage, canOpenProfile, canOpenParentReport, isPlatform, canOpenGradingRecords,
  institutions, loadInstitutions, institutionName, loading, studentList, total, pageNum, pageSize,
  searchForm, gradeOptions, fetchList, handleSearch, handleReset, handleDelete
} = useStudentList()
const {
  dialogVisible, dialogTitle, saving, formData, handleIdCardInput, handleAdd, handleEdit, handleSubmit,
  handleResetPassword
} = useStudentForm({ isPlatform, loadInstitutions, refresh: fetchList })
const {
  assignmentStudent, assignmentsVisible, assignedTeachers, teacherOptions, teacherId, loadingAssignments,
  searchingTeachers, searchTeachers, openAssignments, saveAssignment
} = useStudentAssignments()

const detailVisible = ref(false)
const detailData = ref<StudentInfo | null>(null)
const importVisible = ref(false)
async function openImport() {
  try { await loadInstitutions(); importVisible.value = true }
  catch { /* 请求层显示错误 */ }
}
function imported() {
  pageNum.value = 1
  void fetchList()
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

// 学生端登录开关（C）：默认关闭；开启依赖总开关 A，不依赖机构开关 B
const accessTarget = ref<StudentInfo>()
const accessOpen = ref(false)
const accessSaving = ref(false)
const accessEnabled = ref(false)
const accessGlobalEnabled = ref<boolean>()

function openStudentAccess(row: StudentInfo) {
  accessTarget.value = row
  accessEnabled.value = row.studentAccessEnabled === true
  accessGlobalEnabled.value = undefined
  accessOpen.value = true
  // 开启 C 依赖总开关 A，打开弹窗时读取一次以决定是否允许打开开关
  void getStudentAccess().then(res => { accessGlobalEnabled.value = res.data }).catch(() => {})
}

async function saveStudentAccess() {
  const row = accessTarget.value
  if (!row || accessSaving.value) return
  accessSaving.value = true
  try {
    await setStudentAccess(row.id, accessEnabled.value)
    row.studentAccessEnabled = accessEnabled.value
    accessOpen.value = false
    ElMessage.success(accessEnabled.value ? '已允许该学生登录学生端' : '已关闭该学生的学生端登录')
  } catch { /* 请求层显示错误 */ }
  finally { accessSaving.value = false }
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
        <el-table-column class-name="table-action-column" label="操作" :width="canOpenGradingRecords ? 420 : canManage ? 356 : (canOpenProfile || canOpenParentReport) ? 200 : 80" fixed="right" align="center">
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
              <el-button v-if="canManage" type="primary" size="small" link @click="openStudentAccess(row)">学生端登录</el-button>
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

    <el-dialog v-model="accessOpen" :title="`学生端登录权限 · ${accessTarget?.userName || ''}`" width="min(94vw, 440px)">
      <el-space wrap>
        <el-switch aria-label="允许该学生登录学生端" v-model="accessEnabled"
          :disabled="accessSaving || (accessGlobalEnabled !== true && !accessEnabled)" />
        <span>{{ accessEnabled ? '允许该学生登录学生端' : '不允许该学生登录学生端' }}</span>
      </el-space>
      <el-alert v-if="accessGlobalEnabled === false" style="margin-top:12px" type="warning" :closable="false"
        title="学生端总开关（A）未开启，需先到「功能权限 → 学生端开放管理」开启总开关后才能开启学生端登录。" />
      <p style="margin-top:12px;color:#909399;font-size:12px;line-height:1.6">
        默认关闭。开启后该学生即可登录学生端（无需机构开关 B）；关闭学生端总开关（A）时所有学生立即无法使用且该开关会被重置为关闭。
      </p>
      <template #footer>
        <el-button :disabled="accessSaving" @click="accessOpen = false">取消</el-button>
        <el-button type="primary" :loading="accessSaving" @click="saveStudentAccess">保存</el-button>
      </template>
    </el-dialog>

    <StudentDetailDialog v-model="detailVisible" :detail-data="detailData" :can-manage="canManage" />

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
