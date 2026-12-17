<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import TeacherAvailability from './TeacherAvailability.vue'
import ClassDetailDialog from './components/ClassDetailDialog.vue'
import AssignHomeworkDialog from '@/views/exam/AssignHomeworkDialog.vue'
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { classDelete, classDetail } from '@/api/student'
import { useUserStore } from '@/stores/modules/user'
import { useClassList } from './composables/useClassList'
import { useClassCourseForm } from './composables/useClassCourseForm'
import { useClassOptions } from './composables/useClassOptions'

const router = useRouter()
const permissions = usePermissionStore()
const canViewPlan = computed(() => !permissions.effective.hiddenPages.includes('/edu/plan'))
const userStore = useUserStore()
const teacherWorkspace = computed(() => (userStore.userInfo?.role || userStore.userInfo?.userType) === 'TEACHER')
const canManage = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))
/** 可布置作业的角色：教师与机构管理员；平台管理员没有所属机构，不显示入口。 */
const canAssign = computed(() => ['TEACHER', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))

const {
  loading, classList, total, pageNum, pageSize, searchForm, barRef, fetchList, handleSearch, handleReset
} = useClassList()
const { gradeOptions, classTypeOptions, getGradeLabel, getClassTypeLabel, getStatusTag } = useClassOptions()
const {
  dialogVisible, dialogTitle, saving, submitError, mode, existingClassId, existingOptions, loadingClasses,
  loadingDetails, loadingStudents, teacherOptions, studentOptions, formData, weekdays, scheduleWarnings,
  previewFailed, previewPending, retryPreview, fetchStudents, rememberSelectedStudents, fetchExistingClasses,
  switchMode, loadClass, handleAdd, handleEdit, addStudents, addLessonSlot, updateLessonEnd, handleSubmit
} = useClassCourseForm(fetchList)

const detailVisible = ref(false)
const detailData = ref<any>(null)

const handleDelete = (row: any) => {
  ElMessageBox.confirm(`确定删除「${row.className}」？`, '确认', { type: 'warning' })
      .then(async () => { await classDelete(String(row.id)); ElMessage.success('删除成功'); fetchList() })
      .catch(() => {})
}

const handleDetail = async (row: any) => {
  try {
    const res = await classDetail(String(row.id));
    detailData.value = res.data;
    detailVisible.value = true
  } catch (e) { console.error(e) }
}

// 跳转到课程计划页面
const handleSchedule = (row: any) => {
  router.push({
    path: '/edu/plan',
    query: {
      classId: String(row.id),
      className: row.className
    }
  })
}

/** 布置作业：上传试卷文档后发布到当前班级，学生认领后打印并拍照提交。 */
const homeworkOpen = ref(false)
const homeworkTarget = ref<{ id: string; name: string; grade: string }>()
function assignHomework(row: any) {
  homeworkTarget.value = { id: String(row.id), name: row.className, grade: row.gradeCode || '' }
  homeworkOpen.value = true
}
function onHomeworkPublished() {
  ElMessage.success('作业已发布，学生可在「班级试卷与练习」里认领')
}

onMounted(fetchList)
</script>

<template>
  <div class="class-container" :class="{ 'role-workspace': teacherWorkspace }">
    <WorkspacePageHeader v-if="teacherWorkspace" title="我的班级" description="查看任教班级、学生名单和课程计划。">
      <template v-if="canViewPlan" #default>
        <el-button @click="router.push({ name: 'EduPlan' })">全部课程计划</el-button>
      </template>
    </WorkspacePageHeader>
    <el-card v-if="classList.length > 0" class="class-statistics" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <template #header><span class="card-title">班级人数统计</span></template>
      <div ref="barRef" style="height:280px" />
    </el-card>

    <el-card class="search-card" :class="{ 'workspace-filters': teacherWorkspace }" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <el-form :model="searchForm" inline>
        <el-form-item label="班级"><el-input v-model="searchForm.className" clearable style="width:180px" /></el-form-item>
        <el-form-item label="年级"><el-select v-model="searchForm.gradeCode" clearable style="width:120px"><el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" /></el-select></el-form-item>
        <el-form-item label="状态"><el-select v-model="searchForm.status" clearable style="width:100px"><el-option label="正常" :value="1" /><el-option label="已停用" :value="0" /><el-option label="已结课" :value="2" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card class="roster-card" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <div class="table-header">
        <h2 v-if="teacherWorkspace" class="table-title">班级列表</h2>
        <span v-if="teacherWorkspace" class="roster-count">共 {{ total }} 个班级</span>
        <span v-else class="table-title">班级课程（共 {{ total }} 个）</span>
        <div v-if="!teacherWorkspace" class="class-header-actions">
          <el-button v-if="canViewPlan" @click="router.push({ name: 'EduPlan' })">全部课程计划</el-button>
          <el-button v-if="canManage" type="primary" @click="handleAdd()">新建班级课程</el-button>
        </div>
      </div>
      <el-table :data="classList" v-loading="loading" border stripe>
        <el-table-column prop="className" label="班级" min-width="140" />
        <el-table-column label="年级" width="70"><template #default="{row}">{{ getGradeLabel(row.gradeCode) }}</template></el-table-column>
        <el-table-column label="类型" width="80"><template #default="{row}">{{ getClassTypeLabel(row.classType) }}</template></el-table-column>
        <el-table-column label="人数" width="80"><template #default="{row}">{{ row.currentStudentCount }}/{{ row.maxStudentCount }}</template></el-table-column>
        <el-table-column label="班主任费" width="80"><template #default="{row}">¥{{ row.classFee || 0 }}</template></el-table-column>
        <el-table-column label="课时费" width="80"><template #default="{row}">¥{{ row.hourlyRate || 0 }}</template></el-table-column>
        <el-table-column label="状态" width="70"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column prop="startDate" label="开课日期" width="120">
          <template #default="{ row }">{{ row.startDate || '—' }}</template>
        </el-table-column>
        <el-table-column prop="endDate" label="结束日期" width="120">
          <template #default="{ row }">{{ row.endDate || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" :width="teacherWorkspace ? (canAssign ? 216 : 156) : (canAssign ? 390 : 320)" fixed="right">
          <template #default="{row}">
            <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
            <el-button type="primary" size="small" link v-if="canManage" @click="handleEdit(row)">编辑</el-button>
            <el-button type="primary" size="small" link v-if="canManage" @click="addStudents(row)">增减学生</el-button>
            <el-button type="success" size="small" link v-if="canAssign" @click="assignHomework(row)">布置作业</el-button>
            <el-button v-if="canViewPlan" type="success" size="small" link @click="handleSchedule(row)">课程计划</el-button>
            <el-button type="danger" size="small" link v-if="canManage" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>

    <ClassDetailDialog v-model="detailVisible" :detail-data="detailData" />
    <AssignHomeworkDialog v-model="homeworkOpen" :class-id="homeworkTarget?.id ?? ''"
      :class-name="homeworkTarget?.name ?? ''" :grade="homeworkTarget?.grade ?? ''"
      @published="onHomeworkPublished" />

    <!-- ===== 编辑弹窗：只编辑班级信息 ===== -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="750px" :close-on-click-modal="false"
      destroy-on-close @closed="submitError = ''">
      <el-alert v-if="submitError" :title="submitError" type="error" show-icon :closable="false"
        style="margin-bottom: 16px" />
      <el-form :model="formData" label-width="110px" v-loading="loadingDetails">
        <template v-if="mode !== 'edit' && mode !== 'students'">
          <el-form-item label="班级来源">
            <el-radio-group v-model="mode" @change="switchMode">
              <el-radio-button value="existing">选择已有班级</el-radio-button>
              <el-radio-button value="new">新建班级</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item v-if="mode === 'existing'" label="选择班级" required>
            <el-select v-model="existingClassId" clearable filterable remote reserve-keyword
                       :remote-method="fetchExistingClasses" :loading="loadingClasses"
                       placeholder="输入班级名称搜索" style="width:100%" @change="loadClass">
              <el-option v-for="cls in existingOptions" :key="cls.id"
                         :label="cls.gradeCode ? `${cls.className} · ${getGradeLabel(cls.gradeCode)}` : cls.className"
                         :value="cls.id" />
            </el-select>
          </el-form-item>
        </template>
        <template v-if="mode !== 'existing' || formData.id">
        <template v-if="mode !== 'students'">
        <el-divider content-position="left">班级信息</el-divider>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级名称" required><el-input v-model="formData.className" :disabled="mode === 'existing'" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="年级" required><el-select v-model="formData.gradeCode" :disabled="mode === 'existing'" style="width:100%"><el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" /></el-select></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级类型"><el-select v-model="formData.classType" :disabled="mode === 'existing'" style="width:100%"><el-option v-for="t in classTypeOptions" :key="t.value" :label="t.label" :value="t.value" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="最大人数"><el-input-number v-model="formData.maxStudentCount" :disabled="mode === 'existing'" :min="1" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="教室"><el-input v-model="formData.classroom" :disabled="mode === 'existing'" /></el-form-item>

        <el-divider content-position="left">教师与费用</el-divider>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班主任"><el-select v-model="formData.headTeacherId" filterable clearable style="width:100%"><el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="带班费(元/班)"><el-input-number v-model="formData.headTeacherClassFee" :min="0" :step="10" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="任课教师" required><el-select v-model="formData.assistantTeacherId" filterable clearable style="width:100%"><el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="单节课费用" required><el-input-number v-model="formData.assistantTeacherHourlyRate" :min="0" :max="99999999.99" :precision="2" :step="10" style="width:100%"><template #suffix>元/节</template></el-input-number></el-form-item></el-col>
        </el-row>

        <el-divider content-position="left">课程时间</el-divider>
        <el-form-item label="开课和结束日期">
          <el-space wrap>
            <el-date-picker v-model="formData.startDate" type="date" value-format="YYYY-MM-DD" placeholder="开课日期" />
            <el-date-picker v-model="formData.endDate" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" />
          </el-space>
        </el-form-item>
        <el-form-item v-for="(slot, index) in formData.weekDays" :key="index" :label="`每周时间 ${index + 1}`">
          <el-space wrap>
            <el-select v-model="slot.weekDay" style="width: 92px">
              <el-option v-for="(day, i) in weekdays" :key="day" :label="day" :value="i + 1" />
            </el-select>
            <el-time-picker v-model="slot.startTime" format="HH:mm" value-format="HH:mm" placeholder="开始" style="width:115px" @change="updateLessonEnd(slot)" />
            <el-time-picker v-model="slot.endTime" format="HH:mm" value-format="HH:mm" placeholder="结束" style="width:115px" disabled />
            <el-button type="danger" link @click="formData.weekDays.splice(index, 1)">移除</el-button>
          </el-space>
        </el-form-item>
        <el-form-item>
          <el-button @click="addLessonSlot">添加每周上课时间</el-button>
        </el-form-item>
        <el-alert v-if="scheduleWarnings?.room" type="warning" show-icon :closable="false"
          title="教室已被占用，仍可保存"
          :description="scheduleWarnings.room" style="margin-bottom: 16px" />
        <el-form-item v-if="dialogVisible && canViewPlan && formData.assistantTeacherId">
          <TeacherAvailability :teacher-id="formData.assistantTeacherId" :class-id="formData.id"
            :from="formData.startDate || ''" :to="formData.endDate || ''" :slots="formData.weekDays" />
        </el-form-item>
        <el-form-item label="班级介绍"><el-input v-model="formData.description" :disabled="mode === 'existing'" type="textarea" :rows="3" /></el-form-item>
        </template>

        <el-divider content-position="left">班级学生</el-divider>
        <el-form-item label="选择学生">
          <el-select v-model="formData.selectedStudentIds" multiple filterable remote :remote-method="fetchStudents" :loading="loadingStudents"
                     placeholder="输入本机构学生姓名搜索" style="width:100%" @change="rememberSelectedStudents">
            <el-option v-for="s in studentOptions" :key="s.id" :label="s.userName" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-alert v-if="scheduleWarnings?.students.length" type="error" show-icon :closable="false"
          title="学生上课时间冲突，请调整时间或移除冲突学生">
          <div v-for="warning in scheduleWarnings.students" :key="warning">{{ warning }}</div>
        </el-alert>
        <span v-if="previewPending" role="status">正在检查教室和学生课表…</span>
        <el-alert v-if="previewFailed" type="warning" title="暂时无法检查课表" :closable="false">
          <el-button link type="primary" @click="retryPreview++">重试</el-button>
        </el-alert>
        </template>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" :disabled="loadingDetails || (mode === 'existing' && !formData.id)" @click="handleSubmit">确定</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss" src="./Class.scss"></style>
