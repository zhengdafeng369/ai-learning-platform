<script setup lang="ts">
import { computed, onActivated, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planTeacherOptions, previewTeachingSettlement, saveTeachingSettlement, teachingPayroll,
  teachingSettlementContext, type MonthlyTeachingSalary, type PlanTeacher, type TeachingSettlementContext,
  type TeachingSettlementPreview } from '@/api/course'
import { useUserStore } from '@/stores/modules/user'

const user = useUserStore()
const platform = computed(() => (user.userInfo?.role || localStorage.getItem('role')) === 'SUPER_ADMIN')
const month = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).format())
const teacherId = ref('')
const teachers = ref<PlanTeacher[]>([])
const teachersLoading = ref(false)
const status = ref('pending')
const loading = ref(false)
const failed = ref(false)
const settling = ref(false)
const rows = ref<MonthlyTeachingSalary[]>([])
const detail = ref<MonthlyTeachingSalary>()
const detailVisible = ref(false)
const settlementTeacher = ref<MonthlyTeachingSalary>()
const range = ref<TeachingSettlementContext>()
const preview = ref<TeachingSettlementPreview>()
const endDate = ref('')
const rangeBusy = ref(false)
const rangeFailed = ref(false)
const settlementPreview = computed(() => Boolean(settlementTeacher.value))
const salaryDetails = computed(() => preview.value
  ? { ...preview.value, courseCount: preview.value.lessons.length, hasLessonDetails: true }
  : detail.value)
let dialogSequence = 0
const filtered = computed(() => rows.value.filter(row => (!teacherId.value || teacherId.value === row.teacherId)
  && (status.value === 'all' || (status.value === 'settled' ? Boolean(row.settledAt) : !row.settledAt))
  ))
const formatter = new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' })
const money = (value: number) => formatter.format(Number(value))
const salaryRowKey = (row: MonthlyTeachingSalary) => row.teacherId + ":" + (row.settledAt || "pending")
type CourseCharge = { courseName: string; quantity: number; rate: number; subtotal: number }
const courseCharges = computed(() => {
  const courses = new Map<string, Map<number, CourseCharge>>()
  for (const lesson of salaryDetails.value?.lessons ?? []) {
    const courseName = lesson.courseName?.trim() || '未命名课程'
    const rate = Number(lesson.rate)
    const byRate = courses.get(courseName) ?? new Map<number, CourseCharge>()
    courses.set(courseName, byRate)
    const quantity = (byRate.get(rate)?.quantity ?? 0) + 1
    byRate.set(rate, { courseName, quantity, rate, subtotal: Math.round(rate * 100) * quantity / 100 })
  }
  return [...courses.values()].flatMap(byRate => [...byRate.values()])
})

async function loadTeachers() {
  teachersLoading.value = true
  try { teachers.value = (await planTeacherOptions()).data || [] }
  catch { teachers.value = [] }
  finally { teachersLoading.value = false }
}

let request = 0

async function load() {
  const sequence = ++request
  loading.value = true
  failed.value = false
  rows.value = []
  detailVisible.value = false
  try {
    const { data } = await teachingPayroll(month.value)
    if (request === sequence) rows.value = data
  } catch {
    if (request === sequence) failed.value = true
  } finally {
    if (request === sequence) loading.value = false
  }
}

function showDetails(row: MonthlyTeachingSalary) {
  resetDialog()
  detail.value = row
  detailVisible.value = true
}

function resetDialog() {
  dialogSequence++
  settlementTeacher.value = undefined
  detail.value = undefined
  range.value = undefined
  preview.value = undefined
  endDate.value = ''
  rangeBusy.value = false
  rangeFailed.value = false
}

async function loadRange(row: MonthlyTeachingSalary) {
  const sequence = ++dialogSequence
  rangeBusy.value = true
  rangeFailed.value = false
  try {
    const { data } = await teachingSettlementContext(row.teacherId)
    if (sequence !== dialogSequence) return
    range.value = data
  } catch {
    if (sequence === dialogSequence) rangeFailed.value = true
  } finally {
    if (sequence === dialogSequence) rangeBusy.value = false
  }
}

function openSettlement(row: MonthlyTeachingSalary) {
  resetDialog()
  settlementTeacher.value = row
  detailVisible.value = true
  void loadRange(row)
}

const dateFormat = new Intl.DateTimeFormat('sv-SE', { year: 'numeric', month: '2-digit', day: '2-digit' })
function unavailableDate(date: Date) {
  const value = dateFormat.format(date)
  return !range.value || value < range.value.startDate || value > range.value.maxEndDate
}

async function calculateSettlement() {
  const row = settlementTeacher.value
  const end = endDate.value
  if (!row || !range.value || !end || rangeBusy.value || settling.value) return
  const sequence = ++dialogSequence
  preview.value = undefined
  rangeBusy.value = true
  try {
    const { data } = await previewTeachingSettlement(row.teacherId, end)
    if (sequence === dialogSequence && end === endDate.value) preview.value = data
  } catch { /* 请求层显示错误。 */ }
  finally { if (sequence === dialogSequence) rangeBusy.value = false }
}

async function settle() {
  const row = settlementTeacher.value
  const quote = preview.value
  if (!row || !quote?.lessons.length || quote.endDate !== endDate.value || settling.value) return
  settling.value = true
  try {
    await ElMessageBox.confirm(
      `确认结算「${row.teacherName}」在 ${quote.startDate} 至 ${quote.endDate} 的 ${quote.lessons.length} 节课程，工资合计 ${money(quote.totalSalary)}？`,
      '确认结算', { type: 'warning', confirmButtonText: '保存结算' }
    )
    await saveTeachingSettlement(row.teacherId, quote.endDate, quote.key)
    ElMessage.success('已保存结算记录和课次明细')
    month.value = quote.endDate.slice(0, 7)
    status.value = 'settled'
    detailVisible.value = false
    await load()
  } catch { /* 取消确认或由请求层提示错误。 */ }
  finally { settling.value = false }
}

watch(endDate, () => { preview.value = undefined })

onActivated(() => { void load(); void loadTeachers() })
watch(month, () => { if (!settling.value) void load() })
</script>

<template>
  <el-card shadow="never">
    <template #header><h2 class="title">工资管理</h2></template>
    <el-form inline>
      <el-form-item label="结算月份">
        <el-date-picker v-model="month" type="month" value-format="YYYY-MM" :clearable="false" :disabled="!!settling" />
      </el-form-item>
      <el-form-item label="教师">
        <el-select v-model="teacherId" filterable clearable placeholder="全部教师" :loading="teachersLoading" style="width: 220px">
          <el-option v-for="teacher in teachers" :key="teacher.id" :value="teacher.id"
                     :label="platform && teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="结算状态">
        <el-select v-model="status" style="width: 130px">
          <el-option value="pending" label="未结算" />
          <el-option value="settled" label="已结算" />
          <el-option value="all" label="全部" />
        </el-select>
      </el-form-item>
      <el-form-item><el-button :disabled="loading || !!settling" @click="load()">刷新</el-button></el-form-item>
    </el-form>
    <el-alert v-if="failed" type="error" title="工资明细加载失败，请刷新重试。" :closable="false" />
    <el-table :data="filtered" v-loading="loading" :row-key="salaryRowKey" stripe empty-text="此月份没有符合条件的工资记录">
      <el-table-column prop="teacherName" label="教师" width="110" />
      <el-table-column v-if="platform" prop="tenantName" label="所属机构" min-width="125" />
      <el-table-column prop="courseCount" label="课次" width="85" />
      <el-table-column label="课时工资计算" min-width="260">
        <template #default="{ row }">
          <div v-for="group in row.rateGroups" :key="group.rate" class="formula">
            {{ group.quantity }} 节 × {{ money(group.rate) }} / 节 = {{ money(group.subtotal) }}
          </div>
          <span v-if="!row.hasLessonDetails">历史结算 · 无逐课明细</span>
          <span v-else-if="!row.rateGroups.length">0 节 · {{ money(0) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="工资合计" min-width="170">
        <template #default="{ row }">
          <strong>{{ money(row.totalSalary) }}</strong>
        </template>
      </el-table-column>
      <el-table-column label="结算状态" min-width="145">
        <template #default="{ row }">
          <el-tag :type="row.settledAt ? 'success' : 'warning'">{{ row.settledAt ? '已结算' : '未结算' }}</el-tag>
          <div v-if="row.settledAt" class="calculation">{{ row.settledAt.replace('T', ' ') }}</div>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="150">
        <template #default="{ row }">
          <el-button type="primary" link @click="showDetails(row)">查看明细</el-button>
          <el-button type="success" link :disabled="settling" @click="openSettlement(row)">结算</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="detailVisible"
               :title="settlementTeacher ? settlementTeacher.teacherName + ' · 区间结算' : detail ? detail.teacherName + ' · ' + month + ' 工资明细' : '工资明细'"
               :close-on-click-modal="!settling" :close-on-press-escape="!settling" :show-close="!settling"
               width="min(780px, 94vw)" @close="resetDialog">
      <section v-if="settlementPreview" v-loading="rangeBusy">
        <el-alert v-if="rangeFailed" title="结算区间加载失败，请关闭后重试。" type="error" :closable="false" />
        <template v-if="range">
          <el-descriptions :column="2" border class="settlement-range">
            <el-descriptions-item label="上次结算截止日">{{ range.previousEndDate || '首次结算' }}</el-descriptions-item>
            <el-descriptions-item label="本次起始日">{{ range.startDate }}</el-descriptions-item>
          </el-descriptions>
          <el-form inline @submit.prevent="calculateSettlement">
            <el-form-item label="本次截止日">
              <el-date-picker v-model="endDate" type="date" value-format="YYYY-MM-DD" :disabled-date="unavailableDate"
                              :disabled="rangeBusy || settling" placeholder="选择日期" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" native-type="submit"
                         :disabled="!endDate || rangeBusy || settling">计算预览</el-button>
            </el-form-item>
          </el-form>
          <el-alert v-if="range.startDate > range.maxEndDate" title="已结算到今天，暂无可选的截止日。" type="info" :closable="false" />
          <el-collapse v-if="range.history.length" class="settlement-range">
            <el-collapse-item title="已保存的区间结算">
              <el-table :data="range.history" row-key="endDate" max-height="240">
                <el-table-column prop="startDate" label="开始日期" />
                <el-table-column prop="endDate" label="截止日期" />
                <el-table-column prop="courseCount" label="课次" />
                <el-table-column label="工资总计">
                  <template #default="{ row }">{{ money(Number(row.baseSalary) + Number(row.courseSalary)) }}</template>
                </el-table-column>
              </el-table>
            </el-collapse-item>
          </el-collapse>
        </template>
      </section>
      <div v-if="salaryDetails || range" class="payroll-total">
        <span>
          {{ salaryDetails ? '本次计入的基本工资' : '教师基本工资' }}
          <small v-if="preview?.baseAlreadyPaid" class="calculation">截止日所在月份已计入基本工资</small>
          <small v-else-if="Number(preview?.configuredBaseSalary ?? range?.configuredBaseSalary ?? salaryDetails?.baseSalary) === 0"
                 class="calculation">教师档案的基本工资为 0</small>
          <small v-else-if="preview && !preview.lessons.length" class="calculation">此区间暂无可结算课次</small>
        </span>
        <strong>{{ money(salaryDetails?.baseSalary ?? range?.configuredBaseSalary ?? 0) }}</strong>
      </div>
      <template v-if="salaryDetails">
        <p v-if="preview" class="calculation">
          按实际开课日期统计，同一课次只计一次。旧记录缺少实际开课日期时使用记录日期或计划日期。
        </p>
        <el-alert v-if="!salaryDetails.hasLessonDetails" title="此历史结算仅保存了汇总金额。" type="info" :closable="false" />
        <el-table v-else :data="courseCharges" stripe :empty-text="settlementPreview ? '该区间没有已完成且未结算的课程' : '该月无计入工资的课次'" max-height="360">
          <el-table-column prop="courseName" label="课程名称" min-width="180" />
          <el-table-column label="课程数量" width="120" align="right">
            <template #default="{ row }">{{ row.quantity }} 节</template>
          </el-table-column>
          <el-table-column label="单价" width="130" align="right">
            <template #default="{ row }">{{ money(row.rate) }} / 节</template>
          </el-table-column>
          <el-table-column label="合计" width="130" align="right">
            <template #default="{ row }">{{ money(row.subtotal) }}</template>
          </el-table-column>
        </el-table>
        <div class="payroll-total">
          <span>课程费用小计 · {{ salaryDetails.courseCount }} 节</span><strong>{{ money(salaryDetails.courseSalary) }}</strong>
        </div>
        <div class="payroll-total payroll-grand-total">
          <span>工资总计</span><strong>{{ money(salaryDetails.totalSalary) }}</strong>
        </div>
      </template>
      <template #footer>
        <el-button :disabled="!!settling" @click="detailVisible = false">返回工资列表</el-button>
        <el-button v-if="settlementPreview" type="success" :loading="settling"
                   :disabled="!preview?.lessons.length || rangeBusy" @click="settle">确认结算</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.settlement-range { margin-bottom: 14px; }
.payroll-total { display: flex; justify-content: space-between; padding: 12px 14px; background: var(--el-fill-color-light); }
.payroll-total small { display: block; }
.payroll-grand-total { color: var(--el-color-success-dark-2); }
.title { margin: 0; font-size: 20px; }
.formula { font-variant-numeric: tabular-nums; }
.calculation { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
