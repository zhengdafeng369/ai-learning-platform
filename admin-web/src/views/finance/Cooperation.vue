<script setup lang="ts">
import { computed, onActivated, ref, watch } from 'vue'
import QRCode from 'qrcode'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cooperationNames, cooperationOverview, grantStudentMonths, purchaseStudentMonths, type CooperationOverview } from '@/api/cooperation'
import { rechargeMine, type BillingContact } from '@/api/billing'
import { studentPage, type StudentInfo } from '@/api/student'

const overview = ref<CooperationOverview>()
const setting = computed(() => overview.value?.setting)
const inviteLink = computed(() => {
  if (!setting.value?.inviteCode) return ''
  const url = new URL('login', new URL(import.meta.env.BASE_URL, window.location.origin))
  url.searchParams.set('invite', setting.value.inviteCode)
  return url.href
})
const inviteQr = ref('')
watch(inviteLink, async (url, _, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  inviteQr.value = ''
  if (!url) return
  try {
    const image = await QRCode.toDataURL(url, { width: 240, margin: 3, errorCorrectionLevel: 'M' })
    if (current) inviteQr.value = image
  } catch { if (current) ElMessage.warning('二维码生成失败，可直接分享邀请链接') }
}, { immediate: true })
async function copyInvite() {
  try {
    await navigator.clipboard.writeText(inviteLink.value)
    ElMessage.success('邀请链接已复制')
  } catch { ElMessage.warning('复制失败，请手动复制链接') }
}
const students = ref<StudentInfo[]>([])
const contact = ref<BillingContact | null>(null)
const student = ref<string>()
const grantMonths = ref(1)
const grantId = ref('')
const purchaseMonths = ref(1)
const reference = ref('')
const saving = ref(false)
const purchaseOpen = ref(false)
const pending = ref(false)
const total = computed(() => (Number(setting.value?.studentMonthPrice || 0) * purchaseMonths.value).toFixed(2))

async function searchStudents(name = '') {
  students.value = (await studentPage({ pageNum: 1, pageSize: 50, userName: name })).data.records
}
async function load() {
  overview.value = (await cooperationOverview()).data
  if (setting.value?.mode === 'DEEP') {
    const { data } = await rechargeMine()
    contact.value = data.contact
    pending.value = data.orders.some(row => row.audience === 'STUDENT_MONTHS' && row.status === 'PENDING')
    await searchStudents()
  }
}
watch([student, grantMonths], () => { grantId.value = '' })
async function grant() {
  if (!student.value || !grantMonths.value || saving.value) return
  const target = student.value
  const months = grantMonths.value
  const name = students.value.find(row => String(row.id) === target)?.userName || '所选学生'
  try { await ElMessageBox.confirm(`为${name}开通或续费 ${months} 个月？`, '确认扣除学生月数') }
  catch { return }
  if (saving.value) return
  saving.value = true
  try {
    grantId.value ||= crypto.randomUUID()
    await grantStudentMonths(grantId.value, target, months)
    grantId.value = ''
    student.value = undefined
    ElMessage.success('会员权益已更新')
    await load()
  } finally { saving.value = false }
}
async function purchase() {
  if (!reference.value.trim() || !purchaseMonths.value || saving.value || pending.value) return
  saving.value = true
  try {
    await purchaseStudentMonths(reference.value.trim(), purchaseMonths.value, Number(total.value))
    reference.value = ''
    purchaseOpen.value = false
    ElMessage.success('预购申请已提交，平台审核到账后增加学生月数')
    await load()
  } finally { saving.value = false }
}
onActivated(load)
</script>

<template>
  <el-card>
    <template #header><strong>机构合作</strong></template>
    <el-empty v-if="overview && !setting" description="本机构适用原有收费方案" />
    <template v-if="setting">
      <el-tag>{{ cooperationNames[setting.mode] }}</el-tag>
        <h2>{{ setting.mode === 'DEEP' ? '学生入驻邀请码' : '学生首单邀请码' }}</h2>
        <template v-if="inviteLink">
          <p><strong>{{ setting.inviteCode }}</strong></p>
          <p>{{ setting.mode === 'DEEP' ? '学生扫码注册后会加入本机构，可在本机构学生名单中查看。' : '学生扫码或打开链接即可进入注册，邀请码会自动填写。' }}</p>
          <el-input :model-value="inviteLink" readonly aria-label="学生邀请注册链接">
            <template #append><el-button @click="copyInvite">复制邀请链接</el-button></template>
          </el-input>
          <figure v-if="inviteQr" style="margin: 12px 0">
            <img :src="inviteQr" width="200" height="200" alt="学生注册邀请二维码" />
            <figcaption><a :href="inviteQr" download="学生注册邀请二维码.png">下载二维码</a></figcaption>
          </figure>
        </template>
        <el-alert v-else title="邀请码尚未生成，请联系平台管理员保存合作设置" type="warning" :closable="false" />
      <template v-if="setting.mode === 'DEEP'">
        <h2>可用学生月数 {{ setting.studentMonths }}</h2>
        <p>学生每续费 1 个月扣除 1 个学生月。机构自行决定售价和收款方式。</p>
        <el-button type="primary" :disabled="pending" @click="purchaseOpen = true">{{ pending ? '有预购申请待审核' : '预购学生月数' }}</el-button>
        <router-link to="/finance/access" class="history">查看预购记录</router-link>
        <el-divider />
        <h3>为学生开通或续费</h3>
        <el-form class="grant-form" label-position="top" @submit.prevent="grant">
          <el-form-item label="本机构学生">
            <el-select v-model="student" filterable remote :remote-method="searchStudents" placeholder="输入姓名搜索">
              <el-option v-for="item in students" :key="item.id" :label="item.userName" :value="String(item.id)" />
            </el-select>
          </el-form-item>
          <el-form-item label="续费月数"><el-input-number v-model="grantMonths" :min="1" :max="120" :step-strictly="true" /></el-form-item>
          <el-form-item><el-button type="primary" native-type="submit" :loading="saving" :disabled="!student || !grantMonths || grantMonths > Number(setting.studentMonths)">提交开通或续费</el-button></el-form-item>
        </el-form>
        <h3>开通与续费记录</h3>
        <el-table :data="overview?.grants">
          <el-table-column prop="studentName" label="学生姓名" min-width="150" />
          <el-table-column prop="months" label="扣除月数" min-width="110" />
          <el-table-column prop="from" label="权益起始日" min-width="135" />
          <el-table-column prop="until" label="权益到期日" min-width="135" />
        </el-table>
        <el-dialog v-model="purchaseOpen" title="预购学生月数" width="min(94vw, 520px)">
          <p>请联系平台确认收款方式。转账成功后提交交易流水号。</p>
          <p v-if="contact">
            {{ contact.name }}
            <a v-if="contact.phone" :href="`tel:${contact.phone}`">{{ contact.phone }}</a>
            <a v-if="contact.email" :href="`mailto:${contact.email}`">{{ contact.email }}</a>
          </p>
          <p v-else>平台尚未公布收费联系方式。</p>
          <el-form label-position="top" @submit.prevent="purchase">
            <el-form-item label="学生月数"><el-input-number v-model="purchaseMonths" :min="1" :max="1200" :step-strictly="true" /></el-form-item>
            <p>应付 ¥{{ total }}（{{ purchaseMonths }} × ¥{{ Number(setting.studentMonthPrice).toFixed(2) }}）</p>
            <el-form-item label="转账流水号"><el-input v-model="reference" maxlength="100" /></el-form-item>
            <el-button type="primary" native-type="submit" :loading="saving" :disabled="!reference.trim() || !purchaseMonths || pending">提交预购申请</el-button>
          </el-form>
        </el-dialog>
      </template>
      <template v-else>
        <p>学生首单减免 {{ setting.discountPercent }}%，平台按学生实付金额的 {{ setting.rebatePercent }}% 计算返点。</p>
        <router-link to="/finance/access">查看机构使用权益与续费套餐</router-link>
        <h3>返点明细</h3>
        <el-table :data="overview?.rebates">
          <el-table-column prop="paid" label="实付金额（元）" min-width="140" />
          <el-table-column prop="reward" label="返点（元）" min-width="115" />
          <el-table-column label="状态" min-width="110"><template #default="{ row }">{{ row.status === 'SETTLED' ? '已结算' : '待结算' }}</template></el-table-column>
        </el-table>
      </template>
    </template>
  </el-card>
</template>

<style scoped>
.grant-form { display: flex; flex-wrap: wrap; align-items: end; gap: 0 20px; }
.grant-form .el-select { width: min(260px, 70vw); }
.history, a + a { margin-left: 12px; }
</style>
