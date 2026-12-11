<script setup lang="ts">
import { validNewPassword, passwordHint } from '@/utils/registration'
import { onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { registrationSmsRequired, sendSmsCode } from '@/api/user'
import { useUserStore } from '@/stores/modules/user'
import { registrationDraft } from '@/utils/registrationDraft'
import { cooperationApplicationStatus, tenantRegisterApi } from '@/api/tenant'

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const registrationNeedsSms = ref(true)
onMounted(async () => {
  try {
    registrationNeedsSms.value = (await registrationSmsRequired()).data !== false
  } catch { /* 默认保留校验 */ }
})
const sendingSms = ref(false)
const smsCountdown = ref(0)
let smsTimer: number | undefined
let active = true
onUnmounted(() => {
  active = false
  window.clearInterval(smsTimer)
})

const receiptKey = 'institutionApplicationReceipt'
const receipt = ref(localStorage.getItem(receiptKey) || '')
const applicationStatus = ref('')
const approvedReceipt = ref('')
const loginOpen = ref(false)
const signingIn = ref(false)
const approvedLogin = reactive({ password: '' })
let submittedLogin: { receipt: string; password: string } | undefined
let loginExpiry: number | undefined

function clearSubmittedLogin() {
  submittedLogin = undefined
  window.clearTimeout(loginExpiry)
}

onUnmounted(clearSubmittedLogin)

async function signIn(password: string) {
  if (signingIn.value || approvedReceipt.value !== receipt.value.trim()) return
  if (!password) {
    ElMessage.warning('请输入注册时设置的管理员密码')
    return
  }
  signingIn.value = true
  try {
    const account = await userStore.login({ applicationReceipt: approvedReceipt.value, password })
    if (!account) return
    clearSubmittedLogin()
    loginOpen.value = false
    await router.replace('/')
  } catch {
    clearSubmittedLogin()
    approvedLogin.password = ''
    loginOpen.value = true
  } finally {
    signingIn.value = false
  }
}

function directLogin() {
  if (submittedLogin && submittedLogin.receipt === approvedReceipt.value) {
    void signIn(submittedLogin.password)
    return
  }
  loginOpen.value = true
}
const checkingStatus = ref(false)
const statusLabels = { PENDING: '待审核', APPROVED: '已通过，可用管理员手机号登录', REJECTED: '已驳回' }

async function checkStatus() {
  if (!receipt.value.trim() || checkingStatus.value) return
  const checkedReceipt = receipt.value.trim()
  checkingStatus.value = true
  applicationStatus.value = ''
  approvedReceipt.value = ''
  try {
    const response = await cooperationApplicationStatus(checkedReceipt)
    if (!active || checkedReceipt !== receipt.value.trim()) return
    applicationStatus.value = statusLabels[response.data.status]
    if (response.data.status === 'APPROVED') approvedReceipt.value = checkedReceipt
  } catch { /* The request handler displays the error. */ }
  finally { checkingStatus.value = false }
}

const registerForm = reactive({
  tenantName: '',
  contactPhone: '',
  smsCode: '',
  contactEmail: '',
  address: '',
  adminUserName: '',
  adminPassword: '',
  confirmPassword: '',
  cooperationIntention: ''
})

const draft = registrationDraft('institution', registerForm, [
  'tenantName', 'contactPhone', 'contactEmail', 'address', 'adminUserName', 'cooperationIntention',
])
draft.restore()
watch(registerForm, draft.save)

async function sendVerificationSms() {
  if (sendingSms.value || loading.value || smsCountdown.value > 0) return
  if (!/^1[3-9][0-9]{9}$/.test(registerForm.contactPhone)) {
    ElMessage.warning('请输入有效的 11 位手机号')
    return
  }
  sendingSms.value = true
  try {
    await sendSmsCode(registerForm.contactPhone, 'institution')
    if (!active) return
    const expires = Date.now() + 60_000
    smsCountdown.value = 60
    smsTimer = window.setInterval(() => {
      smsCountdown.value = Math.max(0, Math.ceil((expires - Date.now()) / 1000))
      if (smsCountdown.value === 0) window.clearInterval(smsTimer)
    }, 250)
    ElMessage.success('验证码请求已受理')
  } catch { /* 请求层显示错误 */ }
  finally { sendingSms.value = false }
}

// ============ 校验 ============

const validateForm = (): boolean => {
  if (!registerForm.tenantName) {
    ElMessage.warning('请输入机构名称')
    return false
  }
  if (!registerForm.contactPhone) {
    ElMessage.warning('请输入联系电话')
    return false
  }
  if (!/^1[3-9]\d{9}$/.test(registerForm.contactPhone)) {
    ElMessage.warning('手机号格式不正确')
    return false
  }
  if (registrationNeedsSms.value && !/^[0-9]{6}$/.test(registerForm.smsCode)) {
    ElMessage.warning('请输入 6 位短信验证码')
    return false
  }
  if (registerForm.contactEmail && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(registerForm.contactEmail)) {
    ElMessage.warning('邮箱格式不正确')
    return false
  }
  if (!registerForm.cooperationIntention) {
    ElMessage.warning('请选择合作意向')
    return false
  }
  if (!registerForm.adminUserName || registerForm.adminUserName.length > 64) {
    ElMessage.warning('请输入管理员姓名，最多 64 个字符')
    return false
  }
  if (!registerForm.adminPassword) {
    ElMessage.warning('请输入管理员密码')
    return false
  }
  if (!validNewPassword(registerForm.adminPassword)) {
    ElMessage.warning(passwordHint)
    return false
  }
  if (registerForm.adminPassword !== registerForm.confirmPassword) {
    ElMessage.warning('两次输入的密码不一致')
    return false
  }
  return true
}

// ============ 提交注册 ============

const handleRegister = async () => {
  if (loading.value || !validateForm()) return

  try {
    loading.value = true
    const { confirmPassword, ...submitData } = registerForm
    const response = await tenantRegisterApi(submitData)
    receipt.value = response.data.receipt
    approvedReceipt.value = ''
    clearSubmittedLogin()
    submittedLogin = { receipt: receipt.value, password: submitData.adminPassword }
    loginExpiry = window.setTimeout(clearSubmittedLogin, 15 * 60 * 1000)
    draft.clear()
    try { localStorage.setItem(receiptKey, receipt.value) } catch { /* 回执仍可在当前页查看 */ }
    applicationStatus.value = statusLabels.PENDING
    Object.assign(registerForm, {
      tenantName: '', contactPhone: '', contactEmail: '', address: '', adminUserName: '',
      cooperationIntention: '', smsCode: '', adminPassword: '', confirmPassword: '',
    })
    ElMessage.success('申请已提交，请保存回执查询审核结果')
  } catch (e: any) {
    ElMessage.error(e?.message || '注册失败，请重试')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="register-container">
    <div class="register-box">
      <div class="title-box">
        <h1>机构注册</h1>
        <p>为您的机构开通五彩石</p>
      </div>

      <el-form label-position="top" @submit.prevent="checkStatus">
        <el-form-item label="申请回执">
          <el-input v-model.trim="receipt" aria-label="申请回执" maxlength="36" :disabled="checkingStatus"
                    @input="applicationStatus = ''; approvedReceipt = ''" />
        </el-form-item>
        <el-button native-type="submit" :loading="checkingStatus" :disabled="!receipt">查询审核状态</el-button>
        <p v-if="applicationStatus" role="status">{{ applicationStatus }}</p>
        <el-button v-if="approvedReceipt" type="primary" :loading="signingIn" @click="directLogin">直接登录</el-button>
      </el-form>

      <el-form @keyup.enter="handleRegister" label-position="top">
        <!-- 机构信息 -->
        <div class="section-title">机构信息</div>

        <el-form-item label="机构名称" required>
          <el-input v-model="registerForm.tenantName" placeholder="如：金水区某某辅导班" size="large" clearable />
        </el-form-item>

        <el-form-item label="联系电话（管理员登录手机号）" required>
          <el-input v-model.trim="registerForm.contactPhone" placeholder="11位手机号" inputmode="tel" autocomplete="tel-national" maxlength="11" size="large" clearable />
        </el-form-item>

        <el-form-item v-if="registrationNeedsSms" label="短信验证码" required>
          <el-input v-model.trim="registerForm.smsCode" inputmode="numeric" autocomplete="one-time-code" maxlength="6">
            <template #append><el-button :loading="sendingSms" :disabled="loading || smsCountdown > 0" @click="sendVerificationSms">{{ smsCountdown ? smsCountdown + ' 秒后重发' : '发送短信' }}</el-button></template>
          </el-input>
        </el-form-item>

        <el-form-item label="联系邮箱">
          <el-input v-model="registerForm.contactEmail" placeholder="选填" size="large" clearable />
        </el-form-item>

        <el-form-item label="机构地址">
          <el-input v-model="registerForm.address" placeholder="选填" size="large" clearable />
        </el-form-item>

        <el-form-item label="合作意向" required>
          <el-select v-model="registerForm.cooperationIntention" placeholder="请选择">
            <el-option value="DEEP" label="深度合作 · 免费使用，预购学生月数" />
            <el-option value="GENERAL" label="一般合作 · 机构订阅，学生向平台付费" />
          </el-select>
        </el-form-item>
        <el-divider />

        <!-- 管理员账号 -->
        <div class="section-title">管理员账号</div>

        <el-form-item label="管理员姓名（同时作为机构联系人）" required>
          <el-input v-model.trim="registerForm.adminUserName" placeholder="请输入管理员姓名" maxlength="64" size="large" clearable />
        </el-form-item>

        <el-form-item label="密码" required>
          <el-input v-model="registerForm.adminPassword" placeholder="至少 12 个字符" type="password" show-password size="large" autocomplete="new-password" />
        </el-form-item>

        <el-form-item label="确认密码" required>
          <el-input v-model="registerForm.confirmPassword" placeholder="再次输入密码" type="password" show-password size="large" autocomplete="new-password" />
        </el-form-item>

        <el-button type="primary" size="large" style="width: 100%; margin-top: 16px" :loading="loading" @click="handleRegister">
          提交合作申请
        </el-button>
      </el-form>

      <el-dialog v-model="loginOpen" title="机构管理员登录" width="min(420px, 92vw)"
        :close-on-click-modal="false" @closed="approvedLogin.password = ''">
        <el-form label-position="top" @submit.prevent="signIn(approvedLogin.password)">
          <el-form-item label="密码">
            <el-input v-model="approvedLogin.password" type="password" autocomplete="current-password" show-password />
          </el-form-item>
          <el-button type="primary" native-type="submit" :loading="signingIn">登录</el-button>
        </el-form>
      </el-dialog>

      <div class="bottom-action">
        <span>已有机构账号？</span>
        <span class="link" @click="router.push('/login')">立即登录</span>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.register-container {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: 100vh;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  padding: 20px;
}

.register-box {
  width: 460px;
  padding: 40px;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.15);
}

.title-box {
  text-align: center;
  margin-bottom: 30px;

  h1 {
    font-size: 28px;
    color: #303133;
    margin: 0 0 8px 0;
  }

  p {
    font-size: 14px;
    color: #909399;
    margin: 0;
  }
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
  margin-bottom: 12px;
}

.bottom-action {
  text-align: center;
  margin-top: 20px;
  font-size: 14px;
  color: #909399;

  .link {
    color: #667eea;
    cursor: pointer;
    margin-left: 4px;

    &:hover {
      text-decoration: underline;
    }
  }
}
</style>
