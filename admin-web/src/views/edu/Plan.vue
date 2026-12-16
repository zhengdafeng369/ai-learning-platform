<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import TeacherAvailabilityEditor from './TeacherAvailabilityEditor.vue'
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { usePlanQuery } from './composables/usePlanQuery'
import { usePlanDetail } from './composables/usePlanDetail'
import { usePlanOperations } from './composables/usePlanOperations'
import {
  actionLabels, attendanceLabels, operationColors, operationLabels, statusOf, statusOptions,
  teacherClass, time, timeClass, today
} from './composables/planShared'

const router = useRouter()
const permissions = usePermissionStore()
const canReturnToClass = computed(() => permissions.menuList.some(item =>
  item.path === '/edu/class' || item.children?.some(child => child.path === '/edu/class')))
function returnToClass() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'EduClass') router.back()
  else void router.push({ name: 'EduClass' })
}

const detailState = usePlanDetail()
const {
  role, admin, filters, classOptions, classesLoading, filterTeachers, filterTeachersLoading,
  pageNum, pageSize, rows, total, loading, failed, busy, classLabel, canGenerate, fetchPlans,
  searchClasses, search, reset, generatePlans
} = usePlanQuery(detailState)
const {
  recordPlan, recordVisible, recordLoading, recordFailed, recordPageNum, recordTotal, attendance,
  selected, action, actionVisible, optionsLoading, optionsFailed, teachers, students, form,
  openAction, submitAction, changeStatus, loadRecords, showRecords
} = usePlanOperations(busy, fetchPlans)
const { detail, detailVisible, rosterLoading, rosterFailed, enrolled, onLeave, latestLeave, showDetails } = detailState
</script>

<template>
  <section class="plans responsive-admin-list">
    <header class="page-head">
      <div>
        <h2>课程计划</h2>
        <p>{{ classLabel || (admin ? '查看班级和个人排课，管理每节课的安排。' : '查看任课计划，签到并确认下课。') }}</p>
      </div>
      <div class="head-actions">
        <TeacherAvailabilityEditor v-if="admin && !permissions.effective.readOnlyPages.includes('/edu/plan')" />
        <el-button v-if="canReturnToClass" @click="returnToClass">返回班级课程</el-button>
        <el-button v-if="canGenerate" type="primary" :loading="busy" @click="generatePlans">生成课程计划</el-button>
      </div>
    </header>

    <el-card shadow="never">
      <el-form inline :model="filters" class="filters" @submit.prevent="search">
        <el-form-item v-if="admin" label="班级">
          <el-select v-model="filters.classId" filterable remote clearable placeholder="全部班级"
                     :remote-method="searchClasses" :loading="classesLoading">
            <el-option v-for="item in classOptions" :key="item.id" :label="item.className" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="admin" label="授课教师">
          <el-select v-model="filters.teacherId" filterable clearable placeholder="全部授课教师"
                     :loading="filterTeachersLoading">
            <el-option v-for="teacher in filterTeachers" :key="teacher.id" :value="teacher.id"
                       :label="role === 'SUPER_ADMIN' && teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="课程日期">
          <el-date-picker v-model="filters.dateRange" type="daterange" value-format="YYYY-MM-DD"
                          range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filters.status" clearable placeholder="全部状态">
            <el-option v-for="(entry, value) in statusOptions" :key="value" :label="entry.label" :value="Number(value)" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>

      <el-alert v-if="failed" title="课程计划加载失败，请重新查询。" type="error" :closable="false" />
      <el-table v-loading="loading" :data="rows" row-key="id" stripe empty-text="暂无符合条件的课程">
        <el-table-column label="上课日期" width="120">
          <template #default="{ row }"><span :class="timeClass(row)">{{ row.planDate }}</span></template>
        </el-table-column>
        <el-table-column label="时间" width="134">
          <template #default="{ row }"><span :class="timeClass(row)">{{ time(row.startTime) }} – {{ time(row.endTime) }}</span></template>
        </el-table-column>
        <el-table-column prop="courseName" label="课程" min-width="160" />
        <el-table-column label="学生姓名" min-width="160">
          <template #default="{ row }">{{ row.studentNames?.join('、') || '—' }}</template>
        </el-table-column>
        <el-table-column prop="teacherName" label="教师" min-width="108">
          <template #default="{ row }"><span :class="teacherClass(row)">{{ row.teacherName || '—' }}</span></template>
        </el-table-column>
        <el-table-column label="教室" width="95">
          <template #default="{ row }">{{ row.classroom || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="95">
          <template #default="{ row }"><el-tag :type="statusOf(row.status).type">{{ statusOf(row.status).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" width="248">
          <template #default="{ row }">
            <div class="table-row-actions">
              <el-button link type="primary" @click="showDetails(row)">详情</el-button>
              <el-tooltip v-if="Number(row.status) === 0" :disabled="row.planDate <= today()" content="到上课日期后可签到">
                <span><el-button link type="success" :disabled="busy || row.planDate > today()" @click="changeStatus(row, 'START')">签到上课</el-button></span>
              </el-tooltip>
              <el-button v-if="Number(row.status) === 1" link type="success" :disabled="busy" @click="changeStatus(row, 'COMPLETE')">确认下课</el-button>
              <el-button v-if="admin && [0, 1].includes(Number(row.status)) && (row.classId || row.studentId)"
                         link type="warning" :disabled="busy" @click="openAction(row, 'LEAVE')">学生请假</el-button>
              <el-button v-if="admin && [0, 3].includes(Number(row.status))" link type="primary" :disabled="busy" @click="openAction(row, 'RESCHEDULE')">调课</el-button>
              <el-button v-if="admin && [0, 3].includes(Number(row.status))" link type="danger" :disabled="busy" @click="openAction(row, 'CANCEL')">取消课程</el-button>
              <el-button v-if="[1, 4].includes(Number(row.status))" link type="primary" @click="showRecords(row)">上课记录</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total"
                     :page-sizes="[10, 20, 50]"
                     @current-change="fetchPlans" @size-change="pageNum = 1; fetchPlans()" />
    </el-card>

    <el-dialog v-model="detailVisible" title="课程详情" width="min(560px, 94vw)">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="课程">{{ detail.courseName }}</el-descriptions-item>
        <el-descriptions-item label="课程时间">
          <span :class="timeClass(detail)">{{ detail.planDate }}　{{ time(detail.startTime) }} – {{ time(detail.endTime) }}</span>
          <el-tag v-if="detail.timeChanged" class="assignment-tag" type="danger" size="small">时间已调整</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="授课教师">
          <span :class="teacherClass(detail)">{{ detail.teacherName || '—' }}</span>
          <el-tag v-if="detail.teacherChanged" class="assignment-tag" type="danger" size="small">教师已调整</el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.legacyAdjustment" label="历史调课">
          <span class="assignment-changed">调课前的时间和教师未留存</span>
        </el-descriptions-item>
        <el-descriptions-item label="教室">{{ detail.classroom || '—' }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusOf(detail.status).type">{{ statusOf(detail.status).label }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="学生姓名">
          <span v-if="rosterLoading">加载中…</span>
          <span v-else-if="rosterFailed">名单加载失败</span>
          <span v-else-if="!enrolled.length">暂无学生</span>
          <div v-else class="student-tags">
            <el-tag v-for="student in enrolled" :key="student.id" type="info">{{ student.name }}</el-tag>
          </div>
        </el-descriptions-item>
        <el-descriptions-item label="请假人数">
          <span v-if="rosterLoading">加载中…</span>
          <span v-else-if="rosterFailed">—</span>
          <el-tag v-else :type="onLeave.length ? 'warning' : 'info'">{{ onLeave.length }} 人</el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-if="onLeave.length" label="请假学生">
          <div class="student-tags">
            <el-tag v-for="student in onLeave" :key="student.id" type="warning">{{ student.name }}</el-tag>
          </div>
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.operateType" label="最新变更">
          <el-tag :type="operationColors[detail.operateType] || 'info'">{{ operationLabels[detail.operateType] || detail.operateType }}</el-tag>
          <span class="operation-time">{{ detail.operateTime?.replace('T', ' ') }}</span>
          <template v-if="detail.operateType === 'LEAVE' && !rosterLoading && !rosterFailed">
            <div v-if="latestLeave.length">请假学生：{{ latestLeave.map(student => student.name).join('、') }}</div>
            <div v-else-if="detail.latestLeaveStudentIds === ''">已清空请假名单</div>
            <div v-else>历史记录未区分本次请假的学生，请核对请假名单。</div>
          </template>
          <div v-if="detail.operateReason">{{ detail.operateType === 'LEAVE' ? '事由：' : '' }}{{ detail.operateReason }}</div>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer><el-button @click="detailVisible = false">返回列表</el-button></template>
    </el-dialog>

    <el-dialog v-model="recordVisible" title="本节上课记录" width="min(760px, 94vw)">
      <p v-if="recordPlan" class="context">{{ recordPlan.courseName }} · {{ recordPlan.planDate }}</p>
      <el-alert v-if="recordFailed" type="error" title="上课记录加载失败" :closable="false" />
      <el-table v-loading="recordLoading" :data="attendance" row-key="id" empty-text="暂无上课记录">
        <el-table-column prop="studentName" label="学生" min-width="110">
          <template #default="{ row }">{{ row.studentName || '—' }}</template>
        </el-table-column>
        <el-table-column label="实际开始" min-width="148">
          <template #default="{ row }">{{ row.actualStartTime?.replace('T', ' ') || '—' }}</template>
        </el-table-column>
        <el-table-column label="实际结束" min-width="148">
          <template #default="{ row }">{{ row.actualEndTime?.replace('T', ' ') || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">{{ attendanceLabels[row.status] || '未知' }}</template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="recordPageNum" :page-size="10"
                     :total="recordTotal" @current-change="loadRecords" />
      <template #footer><el-button @click="recordVisible = false">返回列表</el-button></template>
    </el-dialog>

    <el-dialog v-model="actionVisible" :title="actionLabels[action]" width="min(540px, 94vw)"
               :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
      <p v-if="selected" class="context">{{ selected.courseName }} · {{ selected.planDate }} · {{ time(selected.startTime) }} – {{ time(selected.endTime) }}</p>
      <el-alert v-if="optionsFailed" type="error" title="选项加载失败，请关闭后重试。" :closable="false" />
      <el-form v-loading="optionsLoading" :model="form" label-width="90px" :disabled="busy" @submit.prevent="submitAction">
        <el-form-item v-if="action === 'LEAVE'" label="请假学生">
          <el-select v-model="form.studentIds" multiple filterable placeholder="选择本节课实际请假的学生" no-data-text="没有可登记的学生">
            <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
          </el-select>
          <div class="operation-time">保存后以当前勾选名单为准。</div>
        </el-form-item>
        <template v-if="action === 'RESCHEDULE'">
          <el-form-item label="上课日期" required><el-date-picker v-model="form.planDate" type="date" value-format="YYYY-MM-DD" /></el-form-item>
          <el-form-item label="开始时间" required><el-time-picker v-model="form.startTime" format="HH:mm" value-format="HH:mm" /></el-form-item>
          <el-form-item label="结束时间" required><el-time-picker v-model="form.endTime" format="HH:mm" value-format="HH:mm" /></el-form-item>
          <el-form-item label="授课教师" required>
            <el-select v-model="form.teacherId" filterable placeholder="选择本机构教师">
              <el-option v-for="teacher in teachers" :key="teacher.id" :label="teacher.name" :value="teacher.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="教室"><el-input v-model="form.classroom" maxlength="100" /></el-form-item>
        </template>
        <el-form-item label="原因" required><el-input v-model="form.reason" type="textarea" :rows="3" maxlength="200" show-word-limit /></el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="actionVisible = false">返回</el-button>
        <el-button :type="action === 'CANCEL' ? 'danger' : 'primary'" :loading="busy" :disabled="optionsLoading || optionsFailed" @click="submitAction">
          {{ action === 'CANCEL' ? '确认取消课程' : '确认保存' }}
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped src="./Plan.css"></style>
