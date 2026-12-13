<script setup lang="ts">
import { computed, onActivated, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cooperationApplications, cooperationNames, reviewCooperation, pendingCooperationRebates, settleCooperationRebate, type PlatformRebate, type CooperationApplication, type CooperationMode } from '@/api/cooperation'
import { platformBillingDefaults } from '@/api/billing'
import { packagePage, type PackageInfo } from '@/api/package'

const rows = ref<CooperationApplication[]>([])
const rebates = ref<PlatformRebate[]>([])
const packages = ref<PackageInfo[]>([])
const current = ref<CooperationApplication>()
const open = ref(false)
const saving = ref(false)
const form = reactive({ mode: 'DEEP' as CooperationMode, packageId: undefined as number | undefined,
  terms: { studentMonthPrice: 0, discountPercent: 0, rebatePercent: 0 } })

const capacityFields = [
  { key: 'studentLimit', label: '学生人数', unit: '人', description: '机构可管理的学生账号上限。' },
  { key: 'teacherLimit', label: '教师人数', unit: '人', description: '机构可管理的教师账号上限。' },
  { key: 'apiCallLimit', label: '每月 AI 请求', unit: '次', description: '机构共享的业务请求额度，例如上传批改或重新批改。' },
  { key: 'storageLimit', label: '试卷原图存储', unit: ' MB', description: '上传试卷和答题卡原图可占用的总空间。' },
] as const
const selectedCapacity = computed(() => packages.value.find(plan => plan.id === form.packageId))

function limitLabel(value: number | null | undefined, unit: string) {
  return value == null ? '不限' : `${value}${unit}`
}

function capacitySummary(plan: PackageInfo) {
  return capacityFields.map(field => `${field.label} ${limitLabel(plan[field.key], field.unit)}`).join(' · ')
}

async function load() {
  const [applications, plans, payouts] = await Promise.all([cooperationApplications(), packagePage({ pageNum: 1, pageSize: 100 }), pendingCooperationRebates()])
  rows.value = applications.data
  rebates.value = payouts.data
  packages.value = plans.data.records.filter(plan => Number(plan.status) === 1)
}
async function start(row: CooperationApplication) {
  const { data } = await platformBillingDefaults()
  current.value = row
  form.mode = row.intention
  form.packageId = undefined
  Object.assign(form.terms, {
    studentMonthPrice: 0,
    discountPercent: Number(data.general?.discountPercent ?? 0),
    rebatePercent: Number(data.general?.rebatePercent ?? 0)
  })
  open.value = true
}
async function decide(row: CooperationApplication, approve: boolean) {
  if (saving.value) return
  if (!approve) {
    try { await ElMessageBox.confirm(`驳回“${row.name}”的合作申请？`, '确认驳回') }
    catch { return }
  }
  saving.value = true
  try {
    await reviewCooperation(row.id, approve ? { approve, ...form } : { approve })
    open.value = false
    ElMessage.success(approve ? '机构与管理员账号已开通' : '申请已驳回')
    await load()
  } catch { /* 请求层显示失败原因 */ }
  finally { saving.value = false }
}
async function settle(row: PlatformRebate) {
  if (saving.value) return
  try {
    await ElMessageBox.confirm(`确认已向「${row.institution}」支付 ¥${Number(row.reward).toFixed(2)}？`, '登记线下返点')
  } catch { return }
  if (saving.value) return
  saving.value = true
  try {
    await settleCooperationRebate(row.orderId)
    ElMessage.success('已登记返点结算')
    await load()
  } catch { /* 请求层显示失败原因 */ }
  finally { saving.value = false }
}
onActivated(load)
</script>

<template>
  <el-card>
    <template #header><strong>待审核机构合作申请</strong></template>
    <el-table :data="rows" empty-text="暂无待审核申请">
      <el-table-column prop="name" label="机构" min-width="180" />
      <el-table-column prop="phone" label="联系电话" min-width="130" />
      <el-table-column prop="email" label="联系邮箱" min-width="180" />
      <el-table-column prop="adminName" label="管理员账号" min-width="150" />
      <el-table-column label="申请意向" min-width="110"><template #default="{ row }">{{ cooperationNames[(row as CooperationApplication).intention] }}</template></el-table-column>
      <el-table-column label="操作" width="160"><template #default="{ row }">
        <el-button link type="primary" @click="start(row).catch(() => {})">审核</el-button>
        <el-button link type="danger" :disabled="saving" @click="decide(row, false)">驳回</el-button>
      </template></el-table-column>
    </el-table>
    <el-divider />
    <h3>待结算首单返点</h3>
    <el-table :data="rebates" empty-text="暂无待结算返点">
      <el-table-column prop="institution" label="机构" min-width="180" />
      <el-table-column prop="paid" label="学生实付（元）" min-width="140" />
      <el-table-column prop="reward" label="返点金额（元）" min-width="140" />
      <el-table-column label="操作" min-width="150"><template #default="{ row }">
        <el-button link type="primary" :disabled="saving" @click="settle(row)">登记已支付</el-button>
      </template></el-table-column>
    </el-table>
    <el-dialog v-model="open" :title="`审核机构 · ${current?.name || ''}`" width="min(94vw, 520px)">
      <el-form label-position="top">
        <el-form-item label="确认合作模式">
          <el-select v-model="form.mode"><el-option label="深度合作" value="DEEP" /><el-option label="一般合作" value="GENERAL" /></el-select>
        </el-form-item>
        <el-form-item label="机构容量">
          <el-select v-model="form.packageId" placeholder="选择机构容量规格" style="width: 100%">
            <el-option v-for="plan in packages" :key="plan.id" :label="plan.packageName" :value="plan.id!"
              class="capacity-option">
              <strong>{{ plan.packageName }}</strong>
              <small>{{ capacitySummary(plan) }}</small>
            </el-option>
          </el-select>
          <dl v-if="selectedCapacity" class="capacity-details">
            <div v-for="field in capacityFields" :key="field.key">
              <dt>{{ field.label }} · {{ limitLabel(selectedCapacity[field.key], field.unit) }}</dt>
              <dd>{{ field.description }}</dd>
            </div>
          </dl>
        </el-form-item>
        <el-form-item v-if="form.mode === 'DEEP'" label="平台学生月数单价（元 / 学生月）">
          <el-input-number v-model="form.terms.studentMonthPrice" :min="0" :precision="2" />
        </el-form-item>
        <template v-else>
          <el-form-item label="首单优惠比例（%）"><el-input-number v-model="form.terms.discountPercent" :min="0" :max="99" :precision="0" /></el-form-item>
          <el-form-item label="首单返点比例（按实付金额 %）"><el-input-number v-model="form.terms.rebatePercent" :min="0" :max="100" :precision="0" /></el-form-item>
        </template>
      </el-form>
      <template #footer><el-button @click="open = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="!form.packageId || (form.mode === 'DEEP' && !form.terms.studentMonthPrice)" @click="current && decide(current, true)">确认开通</el-button></template>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.capacity-option { height: auto; line-height: 1.45; padding-block: 8px; white-space: normal; }
.capacity-option strong, .capacity-option small { display: block; }
.capacity-option small, .capacity-details dd { color: var(--el-text-color-secondary); }
.capacity-details { width: 100%; margin: 8px 0 0; padding: 10px 12px; display: grid; gap: 8px; line-height: 1.45; background: var(--el-fill-color-light); border-radius: 8px; }
.capacity-details dt { font-weight: 600; }
.capacity-details dd { margin: 2px 0 0; font-size: 12px; }
</style>
