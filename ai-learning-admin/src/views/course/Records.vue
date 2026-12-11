<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElCard } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { teachingRecords, type PersonalLesson } from '@/api/course'
import { teacherFilterOptions, type TeacherFilterOption } from '@/api/teacher'
import { useUserStore } from '@/stores/modules/user'

const props = defineProps<{ embedded?: boolean }>()
const emit = defineEmits<{ details: [lesson: PersonalLesson] }>()
const user = useUserStore()
const route = useRoute()
const router = useRouter()
function returnToTeachers() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'TeacherList') router.back()
  else void router.push({ name: 'TeacherList' })
}
const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
const admin = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(role.value))
const teacherId = ref('')
const choices = ref<TeacherFilterOption[]>([])
const dateRange = ref<[string, string] | null>(null)
const resultRange = ref<[string, string] | null>(null)
const lessons = ref<PersonalLesson[]>([])
const loading = ref(false)
const failed = ref(false)
const optionsLoading = ref(false)
const optionsFailed = ref(false)
let sequence = 0

const selectedName = computed(() => admin.value
  ? choices.value.find(item => item.id === teacherId.value)?.name
  : user.userInfo?.userName || '本人')

async function loadOptions() {
  if (!admin.value) return
  optionsLoading.value = true
  optionsFailed.value = false
  try { choices.value = (await teacherFilterOptions()).data || [] }
  catch { optionsFailed.value = true }
  finally { optionsLoading.value = false }
}

async function loadRecords() {
  const id = ++sequence
  lessons.value = []
  failed.value = false
  loading.value = false
  if ((admin.value && !teacherId.value) || (!admin.value && role.value !== 'TEACHER')) return
  loading.value = true
  try {
    const { data } = await teachingRecords({
      teacherId: admin.value ? teacherId.value : undefined,
      from: dateRange.value?.[0],
      to: dateRange.value?.[1]
    })
    if (id !== sequence) return
    resultRange.value = [data.from, data.to]
    dateRange.value = resultRange.value
    lessons.value = data.lessons
  } catch {
    if (id === sequence) failed.value = true
  } finally {
    if (id === sequence) loading.value = false
  }
}

function resetDates() {
  dateRange.value = null
  void loadRecords()
}

watch(() => (props.embedded || route.name === 'CourseRecord') ? [route.query.teacherId, role.value] : null, key => {
  if (!key) { sequence++; return }
  teacherId.value = admin.value && typeof key[0] === 'string' ? key[0] : ''
  void loadOptions()
  resetDates()
}, { immediate: true })

const formatTime = (value: string) => value?.slice(0, 5) || '—'
</script>

<template>
  <component :is="embedded ? 'section' : ElCard" v-bind="embedded ? {} : { shadow: 'never' }">
    <template v-if="!embedded" #header>
      <div class="record-header">
        <h2>上课记录</h2>
        <el-button v-if="route.query.from === 'teacher-list'" @click="returnToTeachers">返回教师列表</el-button>
      </div>
    </template>
    <el-form inline @submit.prevent="loadRecords">
      <el-form-item v-if="admin" label="授课教师">
        <el-select v-model="teacherId" filterable clearable placeholder="请选择教师" :loading="optionsLoading"
                   style="width: 240px" @change="resetDates">
          <el-option v-for="teacher in choices" :key="teacher.id" :value="teacher.id"
                     :label="role === 'SUPER_ADMIN' && teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="上课日期">
        <el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD"
                        range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" native-type="submit" :loading="loading" :disabled="admin && !teacherId">查询</el-button>
        <el-button :disabled="loading || (admin && !teacherId)" @click="resetDates">最近有课月份</el-button>
      </el-form-item>
    </el-form>
    <el-alert v-if="optionsFailed" title="教师列表加载失败" type="error" :closable="false" />
    <el-alert v-if="failed" title="上课记录加载失败，请重新查询。" type="error" :closable="false" />
    <el-empty v-if="admin && !teacherId" description="请选择教师查看上课记录" />
    <template v-else>
      <div v-if="resultRange && !loading && !failed" class="record-count">
        <span>{{ selectedName || '所选教师' }} · {{ resultRange[0] }} 至 {{ resultRange[1] }}</span>
        <el-tag type="success" size="large">已完成 {{ lessons.length }} 节</el-tag>
      </div>
      <el-table v-loading="loading" :data="lessons" row-key="id" stripe empty-text="所选日期内暂无已完成课程">
        <el-table-column prop="date" label="上课日期" width="125" />
        <el-table-column label="课程时间" width="145">
          <template #default="{ row }">{{ formatTime(row.startTime) }} – {{ formatTime(row.endTime) }}</template>
        </el-table-column>
        <el-table-column prop="courseName" label="课程" min-width="165" />
        <el-table-column prop="teacherName" label="授课教师" min-width="110" />
        <el-table-column prop="classroom" label="教室" width="90" />
        <el-table-column v-if="embedded" label="操作" width="90">
          <template #default="{ row }"><el-button link type="primary" @click="emit('details', row)">详情</el-button></template>
        </el-table-column>
      </el-table>
    </template>
  </component>
</template>

<style scoped>
.record-header, .record-count { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.record-header { justify-content: space-between; }
.record-header h2 { margin: 0; }
.record-count { margin-bottom: 12px; color: var(--el-text-color-secondary); }
</style>
