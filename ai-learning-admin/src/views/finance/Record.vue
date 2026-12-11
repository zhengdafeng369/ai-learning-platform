<script setup lang="ts">
import { computed, onActivated, onDeactivated, ref } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { billingPayments, rechargeLabel, pendingRecharges, decideRecharge, rechargeReviewBalance, type BillingPayment, type RechargeOrder } from '@/api/billing'
const records = ref<BillingPayment[]>([])
const loading = ref(false)
const orders = ref<RechargeOrder[]>([])
const reviewing = ref('')
const balance = ref<number | null>(null)
const insufficient = computed(() => balance.value !== null && orders.value.some(order =>
  order.audience === 'STUDENT' && Number(order.amount) > Number(balance.value)))
const queueFailed = ref(false)
let refreshTimer: ReturnType<typeof setInterval> | undefined

async function review(row: RechargeOrder, approve: boolean) {
  if (reviewing.value) return
  reviewing.value = row.id
  try {
    let received: string | undefined
    if (approve) {
      const { value } = await ElMessageBox.prompt('请核对真实到账记录，再输入实际到账金额（元）。', '确认充值到账', {
        inputPattern: /^\d{1,10}(\.\d{1,2})?$/, inputErrorMessage: '请输入有效金额'
      })
      received = value
    } else {
      await ElMessageBox.confirm('确定驳回这笔申请？', '驳回充值')
    }
    await decideRecharge(row.id, approve, received)
    ElMessage.success(approve ? '充值已入账' : '申请已驳回')
    await load()
  } catch { /* 取消或请求错误 */ }
  finally { reviewing.value = '' }
}
const groups = { STUDENT: '学生', TEACHER: '教师', INSTITUTION: '辅导机构' }
async function load() {
  if (loading.value) return
  loading.value = true
  try {
    const [payments, pending, account] = await Promise.allSettled([billingPayments(), pendingRecharges(), rechargeReviewBalance()])
    if (payments.status === 'fulfilled') records.value = payments.value.data
    queueFailed.value = pending.status === 'rejected'
    if (pending.status === 'fulfilled') orders.value = pending.value.data
    if (account.status === 'fulfilled') balance.value = account.value.data == null ? null : Number(account.value.data)
  } finally { loading.value = false }
}
onActivated(() => {
  void load()
  refreshTimer = setInterval(() => { if (!document.hidden && !reviewing.value) void load() }, 30000)
})
onDeactivated(() => clearInterval(refreshTimer))
</script>

<template>
  <el-card>
    <template #header><strong>收费记录与充值审核</strong></template>
    <h3>待审核充值 <el-button :loading="loading" @click="load">刷新列表</el-button></h3>
    <p v-if="balance !== null">机构可用余额 <strong>¥{{ balance.toFixed(2) }}</strong>
      <el-button link type="primary" @click="$router.push('/finance/access')">充值机构余额</el-button>
    </p>
    <el-alert v-if="insufficient" title="有学生申请超过机构可用余额，请先为机构充值。" type="warning" :closable="false" />
    <el-alert v-if="queueFailed" title="待审核列表加载失败，请刷新重试。" type="error" :closable="false" />
    <p>这里显示用户从「充值与使用权限」或「机构充值与续费」提交的线下转账申请。免收费账号无需申请。</p>
    <el-table :data="orders" v-loading="loading" empty-text="暂无待审核申请">
      <el-table-column prop="targetName" label="充值对象" min-width="120" />
      <el-table-column prop="reference" label="转账凭证号" min-width="160" />
      <el-table-column prop="amount" label="金额（元）" width="115" />
      <el-table-column label="项目" width="130"><template #default="{ row }">{{ row.audience === 'INSTITUTION_WALLET' ? '机构余额充值' : row.audience === 'STUDENT_MONTHS' ? `${row.months} 学生月` : rechargeLabel(row.months, row.days) }}</template></el-table-column>
      <el-table-column label="操作" width="150">
        <template #default="{ row }">
          <el-button link type="success" :disabled="!!reviewing" @click="review(row, true)">确认到账</el-button>
          <el-button link type="danger" :disabled="!!reviewing" @click="review(row, false)">驳回</el-button>
        </template>
      </el-table-column>
    </el-table>
    <h3>已入账记录</h3>
    <el-table :data="records" v-loading="loading" empty-text="暂无缴费记录">
      <el-table-column prop="targetName" label="收费对象" min-width="120" />
      <el-table-column label="群体" width="100"><template #default="{ row }">{{ groups[row.audience as BillingPayment['audience']] }}</template></el-table-column>
      <el-table-column label="金额" width="110"><template #default="{ row }">¥{{ Number(row.amount).toFixed(2) }}</template></el-table-column>
      <el-table-column prop="from" label="生效日期" width="120" />
      <el-table-column prop="until" label="到期日期" width="120" />
      <el-table-column prop="reference" label="缴费凭证号" min-width="150" />
    </el-table>
  </el-card>
</template>
