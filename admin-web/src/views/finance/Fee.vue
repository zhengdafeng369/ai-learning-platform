<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import BillingConfiguration from './BillingConfiguration.vue'
import { useUserStore } from '@/stores/modules/user'
import {
  billingAudiences, billingContact, billingExemption, billingPolicy, billingTargets, billingTrialGrants,
  grantBillingTrial, rechargeLabel, rechargePlans, recordBillingPayment, revokeBillingTrial, saveBillingContact,
  type Audience, type BillingContact, type BillingPolicy, type BillingTarget, type RechargePublication, type TrialGrant
} from '@/api/billing'

const user = useUserStore()
const audience = ref<Audience>('STUDENT')
const query = ref('')
const targets = ref<BillingTarget[]>([])
const policy = ref<BillingPolicy>()
const loading = ref(false)
const saving = ref(false)
const selected = ref<BillingTarget>()
const payment = reactive({ reference: '', months: 1 })
const paymentVisible = ref(false)
const contact = reactive<BillingContact>({ name: '', phone: '', email: '' })
const contactReady = ref(false)
const publication = ref<RechargePublication>()
const publishing = ref(false)
const selectedPaymentPlan = computed(() => selected.value?.plans?.find(plan => Number(plan.months) === payment.months))
const contactSaving = ref(false)
const platformAdmin = computed(() => user.userInfo?.role === 'SUPER_ADMIN')
const trials = ref<TrialGrant[]>([])
const trialTargetId = ref('')
const trialExpires = ref(trialDefaultExpiry())
const trialSaving = ref(false)

/** 默认发放 30 天，与收费方案里的新用户试用保持同一时间感。 */
function trialDefaultExpiry() {
  const date = new Date()
  date.setDate(date.getDate() + 30)
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(date)
}

async function loadTrials() {
  try { trials.value = (await billingTrialGrants()).data } catch { /* 请求层显示错误 */ }
}

async function grantTrial() {
  if (!trialTargetId.value || !trialExpires.value || trialSaving.value) return
  trialSaving.value = true
  try {
    await grantBillingTrial(audience.value, trialTargetId.value, trialExpires.value)
    ElMessage.success('临时试用已发放')
    trialTargetId.value = ''
    await loadTrials()
  } catch { /* 请求层显示错误 */ }
  finally { trialSaving.value = false }
}

async function revokeTrial(row: TrialGrant) {
  try {
    await ElMessageBox.confirm(`撤销「${row.targetName || row.targetId}」的临时试用？撤销后立即按收费规则判定。`, '撤销临时试用')
    await revokeBillingTrial(row.audience, row.targetId)
    ElMessage.success('已撤销临时试用')
    await loadTrials()
  } catch { /* 取消或请求层显示错误 */ }
}
let sequence = 0
let configurationRequest = 0

async function loadContact() {
  try {
    const { data } = await billingContact()
    if (data) Object.assign(contact, data)
    contactReady.value = true
  } catch { /* 请求层显示错误 */ }
}

async function saveContact() {
  contactSaving.value = true
  try {
    await saveBillingContact(contact)
    ElMessage.success('收费联系方式已保存')
  } catch { /* 请求层显示错误 */ }
  finally { contactSaving.value = false }
}

async function loadConfiguration() {
  const request = ++configurationRequest
  const kind = audience.value
  policy.value = undefined
  publication.value = undefined
  try {
    const [rule, plans] = await Promise.all([billingPolicy(kind), rechargePlans(kind)])
    if (request !== configurationRequest || kind !== audience.value) return
    policy.value = rule.data
    publication.value = plans.data
  } catch { /* 请求层显示错误 */ }
}

async function loadTargets() {
  const request = ++sequence
  loading.value = true
  try {
    const { data } = await billingTargets(audience.value, query.value)
    if (sequence === request) targets.value = data
  } catch { /* 请求层显示错误 */ }
  finally {
    if (sequence === request) loading.value = false
  }
}

async function reload() {
  await Promise.all([loadConfiguration(), loadTargets()])
}

async function toggle(target: BillingTarget) {
  try {
    await ElMessageBox.confirm(`确认${target.exempt ? '取消' : '设置'}「${target.name}」免收费？`, '免收费设置')
    await billingExemption(audience.value, target.id, !target.exempt)
    await loadTargets()
  } catch {
    // The request layer displays API errors.
  }
}

function openPayment(target: BillingTarget) {
  selected.value = target
  Object.assign(payment, { reference: '', months: Number(target.plans[0]?.months || 1) })
  paymentVisible.value = true
}

async function pay() {
  if (!selected.value || !payment.reference.trim() || !selectedPaymentPlan.value) return
  saving.value = true
  try {
    await recordBillingPayment(audience.value, selected.value.id, payment)
    paymentVisible.value = false
    ElMessage.success('缴费已登记')
  } catch {
    // The request layer displays API errors.
  } finally {
    saving.value = false
  }
}

onMounted(() => { void reload(); void loadContact(); if (platformAdmin.value) void loadTrials() })
watch(audience, () => { query.value = ''; targets.value = []; void reload() })
</script>

<template>
  <el-card v-loading="loading">
    <template #header><strong>收费方案与缴费登记</strong></template>
    <el-radio-group v-model="audience" :disabled="saving || paymentVisible || publishing">
      <el-radio-button value="STUDENT">学生</el-radio-button>
      <el-radio-button value="TEACHER">教师</el-radio-button>
      <el-radio-button v-if="user.userInfo?.role === 'SUPER_ADMIN'" value="INSTITUTION">辅导机构</el-radio-button>
    </el-radio-group>
    <BillingConfiguration v-if="policy && publication"
      :key="audience" :audience="audience" :policy="policy" :publication="publication"
      :platform-admin="user.userInfo?.role === 'SUPER_ADMIN'"
      v-model:publishing="publishing" @published="reload" />
    <el-button v-else class="reload" @click="loadConfiguration">加载收费方案</el-button>
    <el-divider />
    <h3>收费联系方式</h3>
    <p>{{ user.userInfo?.role === 'SUPER_ADMIN' ? '展示给机构续费用户。' : '仅展示给本机构学生和教师。' }}请填写可公开的收费联系电话或邮箱。</p>
    <el-form v-if="contactReady" inline @submit.prevent="saveContact">
      <el-form-item label="联系人"><el-input v-model="contact.name" maxlength="80" /></el-form-item>
      <el-form-item label="联系电话"><el-input v-model="contact.phone" maxlength="32" /></el-form-item>
      <el-form-item label="联系邮箱"><el-input v-model="contact.email" maxlength="120" /></el-form-item>
      <el-form-item><el-button native-type="submit" :loading="contactSaving">保存联系方式</el-button></el-form-item>
    </el-form>
    <p v-else><el-button @click="loadContact">重新加载联系方式</el-button></p>
    <el-divider />
    <h3>收费对象与缴费记录</h3>
    <p class="help-text">按当前选中的对象类型查询。「设为免费」为单个对象设置豁免。「登记缴费」用于记录已确认收到的线下款项。「缴费记录」可查看已登记的款项。</p>
    <el-space wrap>
      <el-input v-model="query" clearable placeholder="输入姓名或机构名" @keyup.enter="loadTargets" />
      <el-button @click="loadTargets">查询</el-button>
      <el-button @click="$router.push('/finance/record')">缴费记录</el-button>
    </el-space>
    <el-table :data="targets" empty-text="未找到收费对象">
      <el-table-column prop="name" label="收费对象" />
      <el-table-column label="免收费">
        <template #default="{ row }">{{ row.exempt ? '已豁免' : '按当前规则' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="205">
        <template #default="{ row }">
          <el-button link type="primary" @click="toggle(row)">{{ row.exempt ? '取消豁免' : '设为免费' }}</el-button>
          <el-button v-if="row.plans?.length" link type="primary" @click="openPayment(row)">登记缴费</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="platformAdmin" class="trial-grant">
      <el-divider />
      <h3>临时试用</h3>
      <p class="help-text">给未缴费的收费对象临时开通，到期前按「临时试用」放行；同一对象再次发放会覆盖原到期日。与收费方案里的新用户试用相互独立。</p>
      <el-space wrap>
        <el-select v-model="trialTargetId" filterable clearable placeholder="选择收费对象" style="width:220px">
          <el-option v-for="row in targets" :key="row.id" :label="row.name" :value="row.id" />
        </el-select>
        <el-date-picker v-model="trialExpires" type="date" value-format="YYYY-MM-DD" placeholder="到期日" style="width:160px" />
        <el-button type="primary" :loading="trialSaving" :disabled="!trialTargetId || !trialExpires" @click="grantTrial">发放试用</el-button>
      </el-space>
      <p v-if="!targets.length" class="help-text">先在上方查询出对象名单，再从下拉中选择。</p>
      <el-table :data="trials" empty-text="暂无生效中的临时试用" size="small">
        <el-table-column prop="targetName" label="对象" />
        <el-table-column label="类型" width="90">
          <template #default="{ row }">{{ billingAudiences[row.audience as Audience] || row.audience }}</template>
        </el-table-column>
        <el-table-column prop="expiresAt" label="到期日" width="120" />
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="danger" @click="revokeTrial(row)">撤销</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-dialog v-model="paymentVisible" title="登记已收款项" width="460px" append-to-body>
      <p class="help-text">选择缴费周期后自动显示对应金额。核对实收金额后，填写银行或支付平台的交易流水号。</p>
      <el-form label-width="100px">
        <el-form-item label="收费对象">{{ selected?.name }}</el-form-item>
        <el-form-item label="收费金额">¥{{ Number(selectedPaymentPlan?.amount || 0).toFixed(2) }}</el-form-item>
        <el-form-item label="转账凭证号" required><el-input v-model="payment.reference" maxlength="100" placeholder="转账成功页的交易流水号" /></el-form-item>
        <el-form-item label="缴费周期" required>
          <el-select v-model="payment.months">
            <el-option v-for="option in selected?.plans" :key="option.months" :value="Number(option.months)"
              :label="`${rechargeLabel(option.months)}（${option.months} 个月）`" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer><el-button @click="paymentVisible = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="!payment.reference.trim() || !selectedPaymentPlan" @click="pay">确认登记</el-button></template>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.help-text { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.reload { margin-left: 12px; }
</style>
