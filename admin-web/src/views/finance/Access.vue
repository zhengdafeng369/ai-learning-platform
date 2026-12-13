<script setup lang="ts">
import IndependentTeacherInvites from '@/components/IndependentTeacherInvites.vue'
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { useUserStore } from '@/stores/modules/user'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bindStudentInvite, billingAudiences, currentAccess, rechargeLabel, rechargeMine, rechargeOptions, packageFeatures, submitRecharge, submitWalletTopup, type AccessState, type RechargeOrder, type RechargeQuote, type BillingContact, type WalletSummary, type PackageBalance } from '@/api/billing'
import { inviteQuote } from '@/api/cooperation'
import { usePermissionStore } from '@/stores/permission'
const user = useUserStore()
const role = computed(() => user.userInfo?.role || user.userInfo?.userType)
const student = computed(() => role.value === 'STUDENT')
const useWorkspace = computed(() => student.value || role.value === 'TEACHER')
const permissions = usePermissionStore()
const canViewCooperation = computed(() => !permissions.effective.hiddenPages.includes('/finance/cooperation'))
const state = ref<AccessState>()
const loading = ref(false)
const refreshFailed = ref(false)
const orderStatusReady = computed(() => !loading.value && !refreshFailed.value)
const sending = ref(false)
const cooperationMode = ref('')
const institutionName = ref<string | null>()
const canBindInvite = ref(false)
const bindingInvite = ref(false)

async function openInviteBinding() {
  if (bindingInvite.value) return
  bindingInvite.value = true
  try {
    const { value } = await ElMessageBox.prompt(
      '仅适用于一般合作机构。绑定后仍是独立学生账号，同一账号只能绑定一次。',
      '绑定推荐机构', {
        inputPlaceholder: '12 位机构邀请码',
        inputValidator: value => /^[A-Za-z0-9]{12}$/.test(value?.trim() || '') || '请输入有效的 12 位机构邀请码',
        confirmButtonText: '确认绑定', cancelButtonText: '取消'
      }
    )
    await bindStudentInvite(value.trim())
    ElMessage.success('已绑定推荐机构')
    await load()
  } catch { /* 取消或由请求层显示错误 */ }
  finally { bindingInvite.value = false }
}
const acceptsInvite = ref(false)
const invite = ref('')
const registeredInvite = ref<{ code: string; institution: string } | null>()
const effectiveInvite = computed(() => acceptsInvite.value ? (registeredInvite.value?.code || invite.value.trim()) : '')
const checkingInvite = ref(false)
const benefitsUsage = ref<PackageBalance[]>([])
const inviteResult = ref<{ amount: number; discountPercent: number; code: string; term: number }>()
const quote = ref<RechargeQuote | null>(null)
const contact = ref<BillingContact | null>(null)
const orders = ref<RechargeOrder[]>([])
const membershipUntil = ref<string | null>(null)
const applicationOpen = ref(false)
const topupOpen = ref(false)
const wallet = ref<WalletSummary | null>(null)
const topupAmount = ref('')
const validTopupAmount = computed(() => {
  const amount = topupAmount.value.trim()
  return /^[0-9]{1,10}(\.[0-9]{1,2})?$/.test(amount) && /[1-9]/.test(amount)
})
const topupAmountError = computed(() => topupAmount.value && !validTopupAmount.value
  ? '请输入 0.01 至 9,999,999,999.99 元，最多两位小数'
  : '')
const topupReference = ref('')
const walletPending = computed(() => orders.value.some(order => order.audience === 'INSTITUTION_WALLET' && order.status === 'PENDING'))
const pendingOrder = computed(() => orders.value.find(order => order.audience === quote.value?.audience && order.status === 'PENDING'))
const trialUntil = computed(() => state.value?.reason?.includes('试用') ? state.value.validUntil : null)
const reference = ref('')
const months = ref<number>()
const memberActive = computed(() => {
  if (!membershipUntil.value) return false
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
  return membershipUntil.value >= today
})
const studentPurchaseLabel = computed(() => memberActive.value ? '续费会员' : '购买会员')
const payable = computed(() => Number(quote.value?.monthlyAmount) > 0)
const unavailablePlan = computed(() => quote.value?.audience === 'STUDENT' && Number(quote.value.discountPercent) === 0
  ? '学生月费实付比例设为 0%，当前没有可缴费的套餐。请联系收费管理员。'
  : '当前没有可购买的付费套餐，请联系收费管理员。')
const selectedPlan = computed(() => quote.value?.plans.find(plan => Number(plan.months) === months.value))
const deep = computed(() => cooperationMode.value === 'DEEP' && ['STUDENT', 'INSTITUTION'].includes(quote.value?.audience || ''))
const validated = computed(() => !!effectiveInvite.value && inviteResult.value?.code === effectiveInvite.value && inviteResult.value?.term === months.value)
const needsQuote = computed(() => acceptsInvite.value && !!effectiveInvite.value && !validated.value)
const amount = computed(() => Number(validated.value ? inviteResult.value?.amount : selectedPlan.value?.amount))
watch([effectiveInvite, months], () => { inviteResult.value = undefined })
watch([applicationOpen, effectiveInvite, months], () => {
  if (applicationOpen.value && registeredInvite.value && needsQuote.value && !checkingInvite.value) {
    void checkInvite().catch(() => {})
  }
})

async function checkInvite() {
  const code = effectiveInvite.value
  const term = months.value
  if (!code || term == null || checkingInvite.value) return
  checkingInvite.value = true
  try {
    const { data } = await inviteQuote(code, term)
    if (code === effectiveInvite.value && term === months.value) inviteResult.value = { ...data, code, term }
  } finally { checkingInvite.value = false }
}
const planCards = computed(() => {
  const offer = quote.value
  if (!offer) return []
  return rechargeOptions.flatMap(option => {
    const plan = offer.plans.find(item => Number(item.months) === option.months)
    return plan ? [{ ...option, plan }] : []
  })
})

function startPlan(planMonths: number) {
  if (!payable.value || !quote.value?.plans.some(plan => Number(plan.months) === planMonths)) {
    ElMessage.info(unavailablePlan.value)
    return
  }
  months.value = planMonths
  applicationOpen.value = true
}

const statuses = { PENDING: '待审核', APPROVED: '已入账', REJECTED: '已驳回' }

async function submit() {
  if (!payable.value || !selectedPlan.value || !orderStatusReady.value || pendingOrder.value || sending.value || needsQuote.value) return
  sending.value = true
  try {
    await submitRecharge(reference.value.trim(), amount.value, Number(selectedPlan.value.months), acceptsInvite.value ? effectiveInvite.value : undefined, selectedPlan.value.packageVersion)
    reference.value = ''
    invite.value = ''
    applicationOpen.value = false
    ElMessage.success('充值申请已提交，请等待管理员核实到账')
    await load()
  } catch { await load() }
  finally { sending.value = false }
}

async function submitTopup() {
  if (!wallet.value?.topupAllowed || !orderStatusReady.value || walletPending.value || !validTopupAmount.value || !topupReference.value.trim() || sending.value) return
  sending.value = true
  try {
    await submitWalletTopup(topupReference.value.trim(), topupAmount.value.trim())
    topupReference.value = ''
    topupAmount.value = ''
    topupOpen.value = false
    ElMessage.success('机构余额充值申请已提交，平台确认到账后入账')
    await load()
  } catch { await load() }
  finally { sending.value = false }
}

async function load() {
  if (loading.value) return
  loading.value = true
  refreshFailed.value = false
  try {
    const [access, recharge] = await Promise.all([currentAccess(), rechargeMine()])
    state.value = access.data
    quote.value = recharge.data.quote
    benefitsUsage.value = recharge.data.benefitsUsage ?? []
    if (!selectedPlan.value) {
      const first = quote.value?.plans[0]
      months.value = first ? Number(first.months) : undefined
    }
    contact.value = recharge.data.contact
    orders.value = recharge.data.orders
    membershipUntil.value = recharge.data.membershipUntil
    cooperationMode.value = recharge.data.cooperationMode
    institutionName.value = recharge.data.institutionName
    canBindInvite.value = !!recharge.data.canBindInvite
    acceptsInvite.value = recharge.data.acceptsInvite
    registeredInvite.value = recharge.data.registeredInvite
    wallet.value = recharge.data.wallet ?? null
  } catch { refreshFailed.value = true }
  finally { loading.value = false }
}

// 审核状态可能由管理员在其他会话中更新，打开表单和回到窗口时重新核对。
function refreshWhenIdle() { if (!sending.value) void load() }
watch([applicationOpen, topupOpen], ([application, topup]) => {
  if (application || topup) refreshWhenIdle()
})
onActivated(() => {
  refreshWhenIdle()
  window.addEventListener('focus', refreshWhenIdle)
})
onDeactivated(() => window.removeEventListener('focus', refreshWhenIdle))

</script>
<template>
  <section :class="{ 'role-workspace access-workspace': useWorkspace }" v-loading="loading">
    <WorkspacePageHeader v-if="useWorkspace" :title="student ? '充值权限' : '充值与使用权限'"
      description="查看会员有效期、选择续费套餐并跟踪充值审核进度。" />
    <el-alert v-if="useWorkspace && refreshFailed" title="套餐或充值记录加载失败" type="error" :closable="false">
      <el-button link type="primary" @click="load">重试</el-button>
    </el-alert>
    <el-card :shadow="useWorkspace ? 'never' : 'always'">
      <template v-if="!useWorkspace" #header><strong>充值与使用权限</strong></template>
      <el-result class="access-status" :icon="state?.allowed ? 'success' : 'warning'"
                 :title="state?.reason || '正在查询使用权限'">
        <template #sub-title>
          <dl v-if="quote" class="membership">
            <div><dt>会员到期日</dt><dd>{{ membershipUntil || ((payable || (deep && quote.audience === 'STUDENT')) ? '尚未开通会员' : '免收费，无固定到期日') }}</dd></div>
            <div v-if="trialUntil"><dt>试用截止日</dt><dd>{{ trialUntil }}</dd></div>
          </dl>
        </template>
        <template #extra>
          <el-button @click="load">刷新套餐与权限</el-button>
          <el-button v-if="payable && quote?.plans.length" type="primary"
            @click="startPlan(Number(quote.plans[0]?.months))">{{ quote.audience === 'INSTITUTION' ? '机构续费' : quote.audience === 'STUDENT' ? studentPurchaseLabel : '去充值' }}</el-button>
          <el-button v-if="state?.canViewHistory" @click="$router.push('/')">{{ state.allowed ? '进入平台' : '返回查看历史记录' }}</el-button>
        </template>
      </el-result>
      <section v-if="quote?.audience === 'STUDENT'">
        <p>账号归属：{{ institutionName || '独立学生' }}</p>
        <p v-if="registeredInvite">推荐机构：{{ registeredInvite.institution }}</p>
        <el-button v-if="canBindInvite" :loading="bindingInvite" @click="openInviteBinding">绑定推荐机构</el-button>
        <p v-if="payable && !quote.plans.length">收费方案已启用，暂无可购买套餐。请联系收费管理员。</p>
      </section>
      <IndependentTeacherInvites v-if="user.userInfo?.userType === 'INDEPENDENT_STUDENT'" />
      <section v-if="wallet" class="wallet">
        <div><h3>{{ cooperationMode === 'LEGACY' ? '机构余额' : '原机构余额' }}</h3><strong>¥{{ Number(wallet.balance).toFixed(2) }}</strong></div>
        <el-button v-if="wallet.topupAllowed" type="primary" :disabled="walletPending" @click="topupOpen = true">充值机构余额</el-button>
        <p>{{ walletPending ? '已有余额充值申请待平台核实。' : wallet.topupAllowed ? '审核使用机构余额的学生订单时，系统按原订单金额扣款。' : '可查看原机构余额及历史扣款。' }}</p>
      </section>
      <el-alert v-if="deep && quote?.audience === 'STUDENT'" title="可自行购买或续费会员，也可由所属机构办理。审核通过后从现有有效期顺延。" type="info" :closable="false" />
      <el-alert v-if="deep && quote?.audience === 'INSTITUTION'" title="机构合作服务免费" type="success" :closable="false">
        <router-link v-if="canViewCooperation" to="/finance/cooperation">管理和预购学生月数</router-link>
      </el-alert>
      <p v-if="deep && quote?.audience === 'STUDENT' && contact" class="contact">
        <span>{{ contact.name }}</span>
        <a v-if="contact.phone" :href="`tel:${contact.phone.replace(/[^+0-9]/g, '')}`">{{ contact.phone }}</a>
        <a v-if="contact.email" :href="`mailto:${contact.email}`">{{ contact.email }}</a>
      </p>
      <p v-if="quote?.audience === 'INSTITUTION' && cooperationMode === 'GENERAL' && canViewCooperation">
        <router-link to="/finance/cooperation">查看学生邀请码和返点</router-link>
      </p>
      <template v-if="quote && !(deep && quote.audience === 'INSTITUTION')">
        <el-divider />
        <h3>{{ billingAudiences[quote.audience] }}收费方案</h3>
        <dl class="offer">
          <div><dt>当前费用</dt><dd>{{ Number(quote.monthlyAmount) > 0 ? `¥${Number(quote.monthlyAmount).toFixed(2)} / 月` : '免费' }}</dd></div>
          <div v-if="Number(quote.monthlyAmount) > 0 && quote.discountPercent < 100"><dt>原价</dt><dd>¥{{ Number(quote.originalPrice).toFixed(2) }} / 月</dd></div>
          <div><dt>新用户试用</dt><dd>{{ quote.trialDays ? `${quote.trialDays} 天` : '无' }}</dd></div>
        </dl>
        <h3>{{ quote.audience === 'INSTITUTION' ? '机构续费套餐' : '当前发布的套餐' }}<span v-if="!payable && quote.plans.length">（标准价）</span></h3>
        <ul v-if="planCards.length" class="plans" :aria-label="quote.audience === 'INSTITUTION' ? '机构续费套餐' : '当前发布的套餐'">
          <li v-for="card in planCards" :key="card.months" :data-months="card.months">
            <button type="button"
              class="plan-card" :class="{ selectable: payable }"
              @click="startPlan(card.months)">
              <span class="plan-duration">{{ card.months }} 个月</span>
              <strong class="plan-title">{{ card.label }}</strong>
              <small v-for="(limit, feature) in card.plan.benefits?.monthly" :key="feature">
                {{ packageFeatures[feature] }} · {{ Number(limit) === 0 ? '未开通' : limit + ' 次/月' }}
              </small>
              <strong class="plan-price">{{ Number(card.plan.amount) > 0 ? `¥${Number(card.plan.amount).toFixed(2)}` : '免费' }}</strong>
              <span v-if="Number(card.plan.discountPercent) < 100 && Number(card.plan.amount) > 0" class="plan-discount">
                套餐实付 {{ card.plan.discountPercent }}%
              </span>
              <span v-if="!payable" class="plan-link">当前不可购买</span>
              <span v-else class="plan-link">{{ quote.audience === 'INSTITUTION' ? '选择并续费' : quote.audience === 'STUDENT' ? studentPurchaseLabel : '选择并充值' }} →</span>
            </button>
          </li>
        </ul>
        <p v-if="!quote.plans.length && quote.audience === 'TEACHER'">平台尚未发布教师套餐。</p>
        <p v-else-if="quote.audience === 'INSTITUTION' && !quote.plans.length">平台尚未发布机构续费套餐。</p>
        <p v-else-if="!payable">{{ unavailablePlan }}</p>
        <div class="billing-contact">
          <h3>联系收费管理员</h3>
          <p v-if="contact" class="contact">
            <span v-if="contact.name">{{ contact.name }}</span>
            <a v-if="contact.phone" :href="`tel:${contact.phone.replace(/[^+0-9]/g, '')}`">{{ contact.phone }}</a>
            <a v-if="contact.email" :href="`mailto:${contact.email}`">{{ contact.email }}</a>
          </p>
          <p v-else>收费管理员尚未发布联系电话或邮箱。</p>
        </div>
      </template>
      <section v-if="benefitsUsage.length">
        <h3>本期功能额度</h3>
        <el-table :data="benefitsUsage" size="small">
          <el-table-column label="功能"><template #default="{ row }">{{ packageFeatures[row.feature as keyof typeof packageFeatures] }}</template></el-table-column>
          <el-table-column prop="limit" label="本期总量" />
          <el-table-column prop="remaining" label="剩余次数" />
          <el-table-column prop="periodStart" label="本期开始" />
        </el-table>
      </section>
      <el-dialog v-if="payable && quote?.plans.length" v-model="applicationOpen" :title="quote.audience === 'INSTITUTION' ? '机构续费申请' : quote.audience === 'STUDENT' ? studentPurchaseLabel + ' · 缴费信息' : '线下充值申请'" width="min(94vw, 520px)" append-to-body>
        <el-form-item label="选择套餐">
          <el-select v-model="months">
            <el-option v-for="plan in quote.plans" :key="plan.months" :value="Number(plan.months)"
              :label="`${rechargeLabel(plan.months)} · ¥${Number(plan.amount).toFixed(2)}`" />
          </el-select>
        </el-form-item>
        <p>此处办理线下缴费。先核对下方应付金额并联系收费管理员确认收款方式，转账后填写交易流水号提交审核。</p>
        <p v-if="contact" class="contact">
          <span>{{ contact.name }}</span>
          <a v-if="contact.phone" :href="`tel:${contact.phone.replace(/[^+0-9]/g, '')}`">{{ contact.phone }}</a>
          <a v-if="contact.email" :href="`mailto:${contact.email}`">{{ contact.email }}</a>
        </p>
        <el-alert v-if="!contact?.phone && !contact?.email" type="warning" :closable="false"
          title="平台尚未配置收费联系方式，请联系平台管理员后再转账。" />
        <p v-if="loading" role="status">正在核对充值申请状态…</p>
        <el-alert v-else-if="refreshFailed" title="暂时无法核对充值申请状态" type="warning" :closable="false">
          <el-button link type="primary" @click="load">重试</el-button>
        </el-alert>
        <el-alert v-else-if="pendingOrder" type="info" :closable="false" title="已有充值申请待审核">
          <p>{{ rechargeLabel(pendingOrder.months, pendingOrder.days) }} · ¥{{ Number(pendingOrder.amount).toFixed(2) }}</p>
          <el-button link type="primary" @click="load">刷新审核状态</el-button>
        </el-alert>
        <el-form label-position="top" @submit.prevent="submit">
          <el-form-item v-if="acceptsInvite && registeredInvite" label="推荐机构">
            <span>{{ registeredInvite.institution }}</span>
            <el-button v-if="needsQuote" link type="primary" :loading="checkingInvite" @click="checkInvite">核算首单优惠</el-button>
          </el-form-item>
          <el-form-item v-else-if="acceptsInvite" label="首单邀请码（选填）">
            <div class="invite-controls">
              <el-input v-model="invite" maxlength="24" placeholder="输入后核算优惠" />
              <el-button :disabled="!invite.trim()" :loading="checkingInvite" @click="checkInvite">核算优惠</el-button>
            </div>
          </el-form-item>
          <el-form-item v-if="validated" label="首单优惠">减免 {{ inviteResult?.discountPercent }}%</el-form-item>
          <el-form-item v-if="selectedPlan && !needsQuote" label="应付金额">{{ rechargeLabel(selectedPlan.months) }} · ¥{{ amount.toFixed(2) }}</el-form-item>
          <el-form-item label="转账凭证号"><el-input v-model="reference" maxlength="100" placeholder="转账成功页的交易流水号" /></el-form-item>
          <el-form-item><el-button type="primary" native-type="submit" :loading="sending"
            :disabled="!selectedPlan || !reference.trim() || !orderStatusReady || !!pendingOrder || needsQuote">提交充值申请</el-button></el-form-item>
        </el-form>
      </el-dialog>
      <el-dialog v-if="wallet?.topupAllowed" v-model="topupOpen" title="充值机构余额" width="min(94vw, 520px)" append-to-body>
        <p>请联系平台确认收款方式，完成转账后填写实际金额和交易流水号。平台核实到账后增加机构余额。</p>
        <p v-if="contact" class="contact">
          <a v-if="contact.phone" :href="`tel:${contact.phone.replace(/[^+0-9]/g, '')}`">{{ contact.phone }}</a>
          <a v-if="contact.email" :href="`mailto:${contact.email}`">{{ contact.email }}</a>
        </p>
        <el-form label-position="top" @submit.prevent="submitTopup">
          <el-form-item label="实付金额（元）" :error="topupAmountError">
            <el-input v-model="topupAmount" inputmode="decimal" placeholder="例如 10000.00" />
          </el-form-item>
          <el-form-item label="转账流水号"><el-input v-model="topupReference" maxlength="100" /></el-form-item>
          <el-button type="primary" native-type="submit" :loading="sending"
            :disabled="!validTopupAmount || !topupReference.trim() || !orderStatusReady || walletPending">提交余额充值申请</el-button>
        </el-form>
      </el-dialog>
    </el-card>
    <el-card v-if="orders.length || useWorkspace" class="order-history" :shadow="useWorkspace ? 'never' : 'always'">
      <template #header><h2>我的充值记录</h2></template>
      <el-table :data="orders" empty-text="暂无充值记录">
        <el-table-column prop="reference" label="凭证号" min-width="160" />
        <el-table-column prop="amount" label="金额（元）" width="115" />
        <el-table-column label="套餐" min-width="130"><template #default="{ row }">{{ row.audience === 'INSTITUTION_WALLET' ? '机构余额充值' : row.audience === 'STUDENT_MONTHS' ? `${row.months} 学生月` : rechargeLabel(row.months, row.days) }}</template></el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag v-if="useWorkspace" :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'warning'">
              {{ statuses[row.status as RechargeOrder['status']] }}
            </el-tag>
            <span v-else>{{ statuses[row.status as RechargeOrder['status']] }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-card v-if="wallet?.entries.length" class="order-history">
      <template #header><h2>机构余额明细</h2></template>
      <el-table :data="wallet.entries">
        <el-table-column label="类型" width="120"><template #default="{ row }">{{ row.movement === 'TOPUP' ? '机构充值' : '学生扣款' }}</template></el-table-column>
        <el-table-column prop="amount" label="金额（元）" width="120" />
        <el-table-column prop="reference" label="凭证号" min-width="160" />
        <el-table-column prop="createdAt" label="入账时间" min-width="160" />
      </el-table>
    </el-card>
  </section>
</template>

<style scoped>
.order-history h2 { margin: 0; font-size: 18px; }
.order-history { margin-top: 16px; }
.access-workspace .order-history { margin-top: 0; }
.access-workspace .access-status {
  background: #eef5ef; border: 1px solid #e0eae1; border-radius: 12px;
  padding: 16px; display: grid; align-items: center;
  grid-template-columns: auto minmax(0, 1fr) auto; gap: 6px 14px; text-align: left;
}
.access-workspace .access-status :deep(.el-result__icon) { grid-row: 1 / span 2; align-self: center; }
.access-workspace .access-status :deep(.el-result__icon svg) { width: 34px; height: 34px; display: block; }
.access-workspace .access-status :deep(.el-result__title) { margin: 0; }
.access-workspace .access-status :deep(.el-result__title p) { font-weight: 650; }
.access-workspace .access-status :deep(.el-result__subtitle) { grid-column: 2; margin: 0; }
.access-workspace .access-status :deep(.el-result__extra) {
  grid-area: 1 / 3 / span 2; margin: 0; display: flex; flex-wrap: wrap; gap: 8px;
}
.access-workspace .access-status :deep(.el-button + .el-button) { margin-left: 0; }
.access-workspace .membership { justify-content: start; }
.access-workspace .offer > div { background: #eef5ef; border-radius: 10px; padding: 10px 14px; }
.access-workspace .offer { gap: 8px; }
.access-workspace .plans li { --accent: #28654e; }
.access-workspace .plan-card {
  background: #f4f8f3; color: #1a3029; border: 1px solid #d7e6d9;
  align-content: stretch; grid-template-rows: auto auto auto 1fr;
}
.access-workspace .plan-card.selectable:hover, .access-workspace .plan-card.selectable:focus-visible {
  background: #e7f1e8; border-color: var(--accent); box-shadow: none;
}
.access-workspace .plan-price, .access-workspace .plan-link { color: #225744; }
.access-workspace .plan-link { grid-row: 5; align-self: end; font-weight: 650; }
.access-workspace .plan-duration, .access-workspace .plan-discount { color: var(--el-text-color-secondary); }
.access-workspace .billing-contact { margin-top: 20px; border-top: 1px solid var(--el-border-color-light); }
@media (max-width: 840px) {
  .access-workspace .access-status { grid-template-columns: auto minmax(0, 1fr); }
  .access-workspace .access-status :deep(.el-result__extra) { grid-area: auto / 1 / auto / -1; margin-top: 6px; }
}
.invite-controls { display: flex; flex-wrap: wrap; gap: 8px; }
.invite-controls .el-input { width: min(240px, 62vw); }
.offer, .contact { display: flex; flex-wrap: wrap; align-items: baseline; gap: 12px 24px; }
.plans { list-style: none; padding: 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 170px), 1fr)); gap: 12px; }
.plans li { --accent: #294770; --tint: #395a8b; min-width: 0; }
.plans li[data-months='3'] { --accent: #155049; --tint: #226e65; }
.plans li[data-months='6'] { --accent: #483065; --tint: #674587; }
.plans li[data-months='12'] { --accent: #634012; --tint: #865b20; }
.plan-card {
  display: grid; align-content: start; gap: 10px; position: relative; box-sizing: border-box;
  width: 100%; height: 100%; min-height: 156px; text-align: start; font: inherit; padding: 16px; border: 2px solid transparent; border-radius: 12px;
  background: linear-gradient(145deg, var(--tint), var(--accent)); color: #fff;
}
.plan-card.selectable { cursor: pointer; }
.plan-card.selectable:hover, .plan-card.selectable:focus-visible { border-color: #fff; box-shadow: 0 0 0 2px var(--accent); }
.plan-link { font-size: 13px; }
.plan-duration { font-size: 12px; }
.plan-title { font-size: 19px; }
.plan-price { font-size: clamp(19px, 3vw, 26px); font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.plan-discount { font-size: 12px; }
.membership { display: flex; flex-wrap: wrap; justify-content: center; gap: 10px 24px; margin: 0; }
.membership dt { color: var(--el-text-color-secondary); font-size: 13px; }
.membership dd { margin: 4px 0 0; font-weight: 600; color: var(--el-text-color-primary); }
.wallet { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 10px; padding: 16px; background: #f0f5fb; border-radius: 8px; }
.wallet h3, .wallet p { margin: 0; }
.wallet strong { display: block; margin-top: 6px; font-size: 25px; }
.wallet p { flex-basis: 100%; }
.offer dt { color: var(--el-text-color-secondary); }
.offer dd { margin: 4px 0 0; font-weight: 600; }
.contact a { color: var(--el-color-primary); overflow-wrap: anywhere; }
</style>
