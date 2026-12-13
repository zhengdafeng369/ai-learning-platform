<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  billingAudiences, packageFeatures, platformBillingDefaults, publishBillingConfiguration, rechargeOptions, saveDeepBillingDraft,
  type Audience, type BillingPolicy, type GeneralCooperationTerms, type PackageBenefits, type PackageFeature, type RechargePublication
} from '@/api/billing'

const props = defineProps<{ audience: Audience; policy: BillingPolicy; publication: RechargePublication; platformAdmin: boolean }>()
const emit = defineEmits<{ published: [] }>()
const publishing = defineModel<boolean>('publishing', { required: true })
const recommendation = {
  STUDENT: { price: 90, monthly: { GRADING: 12, SIMILAR: 60 } },
  TEACHER: { price: 149, monthly: { GRADING: 40, ASSEMBLY: 8, RECOGNITION: 30 } },
  INSTITUTION: { price: 199, monthly: {} }
}
const features = computed(() => props.platformAdmin ? Object.keys(recommendation[props.audience].monthly) as PackageFeature[] : [])
const featureHelp: Record<PackageFeature, string> = {
  GRADING: '整份试卷成功批改一次计 1 份',
  SIMILAR: '成功生成一道同类题计 1 道',
  ASSEMBLY: '成功生成一套试卷计 1 套',
  RECOGNITION: '成功执行一次拍照识题计 1 次'
}
const institution = computed(() => props.platformAdmin && props.audience === 'INSTITUTION')
const draft = reactive({
  paymentRequired: props.policy.paymentRequired,
  trialDays: Number(props.policy.trialDays),
  price: Number(props.policy.price),
  discountPercent: Number(props.policy.discountPercent)
})
const rows = reactive(rechargeOptions.map(({ months, label }) => ({
  months, label, enabled: props.publication.months.map(Number).includes(months),
  ratio: Number(props.publication.discounts?.[months] ?? 100),
  monthly: Object.fromEntries(
    Object.entries(props.publication.benefits?.[months]?.monthly ?? {}).map(([feature, limit]) => [feature, Number(limit)])
  ) as Partial<Record<PackageFeature, number | undefined>>
})))
const general = reactive<Partial<GeneralCooperationTerms>>({})
const deepPrices = ref<number[]>([])
const loadingTerms = ref(false)
const termsReady = ref(false)
const savingDeep = ref(false)
const tiers = ['50–199 学生月', '200–499 学生月', '500 学生月及以上']
const enabled = computed(() => rows.filter(row => row.enabled))
const inRange = (value: number | undefined, min: number, max: number) =>
  value != null && Number.isFinite(value) && value >= min && value <= max
const integerInRange = (value: number | undefined, min: number, max: number) =>
  Number.isInteger(value) && inRange(value, min, max)
const hasTerms = computed(() => general.discountPercent != null || general.rebatePercent != null)
const valid = computed(() => (!institution.value || termsReady.value)
  && inRange(draft.price, 0, 833333333.33)
  && integerInRange(draft.trialDays, 0, 365) && integerInRange(draft.discountPercent, 0, 100)
  && (enabled.value.length > 0 || !props.publication.months.length)
  && enabled.value.every(row => integerInRange(row.ratio, 1, 100)
    && features.value.every(feature => row.monthly[feature] == null || integerInRange(row.monthly[feature], 0, 100000)))
  && (!institution.value || !hasTerms.value
    || (integerInRange(general.discountPercent, 0, 99) && integerInRange(general.rebatePercent, 0, 100))))
const monthlyCents = computed(() => Math.round(Math.round((draft.price || 0) * 100) * (draft.discountPercent || 0) / 100))

function total(months: number, ratio: number) {
  if (!draft.paymentRequired || !monthlyCents.value || !ratio) return '—'
  return '¥' + (Math.max(1, Math.round(monthlyCents.value * months * ratio / 100)) / 100).toFixed(2)
}

function loadRecommendation() {
  const preset = recommendation[props.audience]
  Object.assign(draft, { paymentRequired: true, price: preset.price, discountPercent: 100 })
  const ratios = [100, 90, 85, 80]
  rows.forEach((row, index) => Object.assign(row, { enabled: true, ratio: ratios[index]!, monthly: { ...preset.monthly } }))
  if (institution.value) Object.assign(general, { discountPercent: 5, rebatePercent: 15 })
  ElMessage.info('已填入推荐值，确认发布后才会生效')
}

async function loadTerms() {
  loadingTerms.value = true
  try {
    const { data } = await platformBillingDefaults()
    if (data.general) {
      general.discountPercent = Number(data.general.discountPercent)
      general.rebatePercent = Number(data.general.rebatePercent)
    }
    deepPrices.value = data.deepPrices.map(Number)
    termsReady.value = true
  } catch { /* 由请求层显示错误 */ }
  finally { loadingTerms.value = false }
}

async function publish() {
  if (!valid.value || publishing.value || savingDeep.value) return
  const benefits: Record<number, PackageBenefits> | undefined = features.value.length ? {} : undefined
  if (benefits) for (const row of enabled.value) {
    const monthly = Object.fromEntries(Object.entries(row.monthly).filter(([, limit]) => limit != null))
    if (Object.keys(monthly).length) benefits[row.months] = { monthly }
  }
  const payload = {
    policy: { ...draft },
    plans: {
      months: enabled.value.map(row => row.months),
      discounts: Object.fromEntries(enabled.value.map(row => [row.months, row.ratio])),
      benefits
    },
    general: institution.value && hasTerms.value ? { ...general } as GeneralCooperationTerms : undefined
  }
  publishing.value = true
  try {
    const warning = draft.paymentRequired && monthlyCents.value > 0
      ? '超过试用期且未缴费的账号将按收费规则校验。' : ''
    await ElMessageBox.confirm(
      `发布${billingAudiences[props.audience]}收费方案？${warning}已有会员及待审核订单沿用原权益。`,
      '确认发布收费方案', { confirmButtonText: '确认发布', cancelButtonText: '继续编辑', type: 'warning' }
    )
    await publishBillingConfiguration(props.audience, payload)
    ElMessage.success('收费方案已发布')
    emit('published')
  } catch { /* 取消或由请求层显示错误 */ }
  finally { publishing.value = false }
}

async function saveDeep() {
  if (savingDeep.value || publishing.value) return
  savingDeep.value = true
  try {
    await saveDeepBillingDraft(deepPrices.value)
    ElMessage.success('深度合作待启用价格已保存')
  } catch { /* 由请求层显示错误 */ }
  finally { savingDeep.value = false }
}

onMounted(() => { if (institution.value) void loadTerms() })
</script>

<template>
  <section class="configuration">
    <div class="configuration-heading">
      <h3>收费方案</h3>
      <el-button v-if="platformAdmin" :disabled="publishing || (institution && !termsReady)" @click="loadRecommendation">
        载入推荐默认值
      </el-button>
    </div>
    <p v-if="platformAdmin">页面打开时显示当前生效配置。「载入推荐默认值」会替换表单中的待发布值，确认发布后才生效。</p>
    <details class="configuration-help">
      <summary>查看收费规则与套餐说明</summary>
      <dl>
        <dt>启用收费</dt><dd>控制当前对象是否按本方案收费。关闭或折后月费为 0 时，该规则按免费使用处理。</dd>
        <dt>新用户免费天数</dt><dd>从账号或机构创建日开始计算。填 0 表示本规则没有新用户免费期。</dd>
        <dt>每月原价与月费实付比例</dt><dd>两者相乘得到折后月费。填 100% 按原价计算，填 90% 表示打九折。</dd>
        <dt>在售套餐</dt><dd>勾选的期限可供用户购买。月卡、季卡、半年卡、年卡分别为 1、3、6、12 个月。</dd>
        <dt>套餐实付比例与总价</dt><dd>实付总价为折后月费 × 月数 × 套餐实付比例。比例为 100% 时按折后月费乘月数。</dd>
        <template v-if="features.length">
          <dt>每月功能额度</dt>
          <dd>按会员开通日起算，每个会员月重新计算。{{ features.map(key => featureHelp[key]).join('，') }}。</dd>
        </template>
        <dt>确认发布</dt><dd>确认后一次提交收费规则和套餐，供后续订单使用。已有会员和待审核订单沿用原权益。</dd>
      </dl>
    </details>
    <el-form :disabled="publishing" label-position="top" @submit.prevent="publish">
      <el-space wrap>
        <el-form-item label="启用收费"><el-switch v-model="draft.paymentRequired" /></el-form-item>
        <el-form-item label="新用户免费天数"><el-input-number v-model="draft.trialDays" :min="0" :max="365" :precision="0" /></el-form-item>
        <el-form-item label="每月原价（元）"><el-input-number v-model="draft.price" :min="0" :max="833333333.33" :precision="2" /></el-form-item>
        <el-form-item label="月费实付比例（%）"><el-input-number v-model="draft.discountPercent" :min="0" :max="100" :precision="0" /></el-form-item>
        <el-form-item label="折后月费"><strong>{{ draft.paymentRequired ? '¥' + (monthlyCents / 100).toFixed(2) : '免费' }}</strong></el-form-item>
      </el-space>
      <p v-if="features.length">月额度留空沿用原权限，填 0 关闭对应功能。操作失败后会释放预占额度。</p>
      <el-table :data="rows" size="small">
        <el-table-column label="在售套餐" min-width="125">
          <template #default="{ row }"><el-checkbox v-model="row.enabled">{{ row.label }}</el-checkbox></template>
        </el-table-column>
        <el-table-column label="套餐实付比例（%）" min-width="170">
          <template #default="{ row }">
            <el-input-number v-model="row.ratio" :disabled="!row.enabled" :min="1" :max="100" :precision="0" :aria-label="row.label + '实付比例'" />
          </template>
        </el-table-column>
        <el-table-column label="实付总价" min-width="110">
          <template #default="{ row }">{{ row.enabled ? total(row.months, row.ratio) : '—' }}</template>
        </el-table-column>
        <el-table-column v-for="feature in features" :key="feature" :label="packageFeatures[feature] + '／月'" min-width="165">
          <template #default="{ row }">
            <el-input-number v-model="row.monthly[feature]" :disabled="!row.enabled" :min="0" :max="100000" :precision="0"
              placeholder="沿用原权限" :aria-label="row.label + packageFeatures[feature]" />
          </template>
        </el-table-column>
      </el-table>
      <template v-if="institution">
        <template v-if="termsReady">
          <p>学生使用有效邀请码时，首单减免从套餐总价扣除。首笔充值审核通过后，按实际付款金额计算机构返点。这两项是后续一般合作机构审核的默认值。</p>
          <el-space wrap>
            <el-form-item label="学生首单减免（%）"><el-input-number v-model="general.discountPercent" :min="0" :max="99" :precision="0" placeholder="未设置" /></el-form-item>
            <el-form-item label="机构返点（实付金额 %）"><el-input-number v-model="general.rebatePercent" :min="0" :max="100" :precision="0" placeholder="未设置" /></el-form-item>
          </el-space>
        </template>
        <p v-else><el-button :loading="loadingTerms" @click="loadTerms">加载合作条款</el-button></p>
      </template>
      <p v-if="!enabled.length && publication.months.length">请至少保留一档在售套餐。</p>
      <el-button class="publish" type="primary" native-type="submit" :loading="publishing" :disabled="!valid || savingDeep">确认发布</el-button>
    </el-form>
    <template v-if="institution && termsReady">
      <el-divider />
      <h4>深度合作预购参考价 <el-tag type="info">待启用</el-tag></h4>
      <p>按单笔预购量分档，下方填写每个学生月的参考单价。保存只更新草稿，学生月数绑定功能额度后才可启用阶梯价。</p>
      <el-form :disabled="savingDeep || publishing" label-position="top">
        <el-space wrap>
          <el-form-item v-for="(tier, index) in tiers" :key="tier" :label="tier + '（元／学生月）'">
            <el-input-number v-model="deepPrices[index]" :min="0.01" :max="8333333.33" :precision="2" />
          </el-form-item>
        </el-space>
        <div><el-button :loading="savingDeep" @click="saveDeep">保存待启用价格</el-button></div>
      </el-form>
    </template>
  </section>
</template>

<style scoped>
.configuration { margin-block: 20px; }
.configuration-heading { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.configuration p { color: var(--el-text-color-secondary); }
.publish { margin-top: 12px; }
  .configuration-help { margin-bottom: 12px; color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
  .configuration-help summary { cursor: pointer; color: var(--el-color-primary); }
  .configuration-help dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 12px; }
  .configuration-help dt { font-weight: 600; }
  .configuration-help dd { margin: 0; }
</style>
