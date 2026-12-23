<script setup lang="ts">
import { schoolStages, stageOfGrade, schoolSubjects, validEmail, validIdCard, validNewPassword, passwordHint, identityFromIdCard } from '@/utils/registration'
import { computed, reactive, ref, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { registerApi, sendSmsCode, resetPasswordBySms, previewStudentInvite, registrationSmsRequired, studentRegistrationEnabled } from '@/api/user'
import { registrationDraft } from '@/utils/registrationDraft'
import { takeLoginNotice } from '@/utils/loginNotice'
import { useUserStore } from '@/stores/modules/user'

const router = useRouter()
const route = useRoute()
const linkedInvite = typeof route.query.invite === 'string' && /^[A-Za-z0-9]{12}$/.test(route.query.invite) ? route.query.invite.toUpperCase() : ''
const userStore = useUserStore()

const mode = ref<'login' | 'register' | 'reset'>(linkedInvite ? 'register' : 'login')
/** 退出原因（闲置超时、会话失效），由登录页展示一次。 */
const notice = ref(takeLoginNotice())
const loading = ref(false)
const loginError = ref('')
const clock = ref(Date.now())
const nextSms = ref(0)
const sendingSms = ref(false)
const smsCountdown = computed(() => Math.max(0, Math.ceil((nextSms.value - clock.value) / 1000)))
let timer: number | undefined

const loginForm = reactive({ phone: '', password: '' })
watch(loginForm, () => { loginError.value = '' })
const accountForm = reactive({
  userName: '', phone: '', smsCode: '', inviteCode: linkedInvite, password: '', confirmPassword: '',
  role: 'INDEPENDENT_STUDENT', email: '', idCard: '', subject: '', grade: '', address: '', birthday: '', gender: undefined as number | undefined
})
const draft = registrationDraft('personal', accountForm, [
  'userName', 'phone', 'inviteCode', 'role', 'email', 'subject', 'grade', 'address', 'birthday', 'gender',
])
const gradeStage = ref(stageOfGrade(accountForm.grade))
const gradeOptions = computed(() => schoolStages.find(item => item.stage === gradeStage.value)?.grades ?? [])
watch(() => accountForm.grade, grade => {
  const stage = stageOfGrade(grade)
  if (stage) gradeStage.value = stage
})
const inviteOverride = linkedInvite ? { inviteCode: linkedInvite, role: 'INDEPENDENT_STUDENT' } : {}
if (draft.restore(inviteOverride)) mode.value = 'register'
watch(accountForm, () => {
  if (mode.value === 'register') draft.save()
})

// 学生端总开关（A）关闭时，登录页不展示「学生」注册身份；独立教师注册不受影响
const studentRegistrationAllowed = ref(true)
const roleOptions = computed(() => studentRegistrationAllowed.value
  ? [
      { label: '学生', value: 'INDEPENDENT_STUDENT' },
      { label: '独立教师', value: 'INDEPENDENT_TEACHER' }
    ]
  : [{ label: '独立教师', value: 'INDEPENDENT_TEACHER' }])

const invitePreview = ref<{ institution: string; mode: 'GENERAL' | 'DEEP' }>()
let inviteRequest = 0
watch(() => accountForm.role, role => {
  if (role === 'INDEPENDENT_STUDENT') {
    accountForm.subject = ''
  } else {
    accountForm.inviteCode = ''
    accountForm.grade = ''
    gradeStage.value = ''
  }
})

watch(() => accountForm.inviteCode, () => {
  inviteRequest++
  invitePreview.value = undefined
})
async function confirmInvite() {
  const code = accountForm.inviteCode
  if (!/^[A-Za-z0-9]{12}$/.test(code)) return
  const request = ++inviteRequest
  try {
    const result = await previewStudentInvite(code)
    if (request === inviteRequest && code === accountForm.inviteCode) invitePreview.value = result.data
  } catch { /* 请求层显示错误 */ }
}

const registrationNeedsSms = ref(true)
watch(mode, async value => {
  if (value !== 'register') return
  registrationNeedsSms.value = true
  try {
    registrationNeedsSms.value = (await registrationSmsRequired()).data !== false
  } catch { /* 默认保留校验 */ }
}, { immediate: true })

onMounted(() => {
  timer = window.setInterval(() => { clock.value = Date.now() }, 1000)
  if (mode.value === 'register' && accountForm.inviteCode) void confirmInvite()
  void studentRegistrationEnabled().then(res => {
    studentRegistrationAllowed.value = res.data !== false
    // 开关关闭时把默认/草稿里的学生身份切回独立教师，避免提交时再被后端拒绝
    if (!studentRegistrationAllowed.value && accountForm.role === 'INDEPENDENT_STUDENT') {
      accountForm.role = 'INDEPENDENT_TEACHER'
    }
  }).catch(() => { /* 读取失败保留两种身份，提交时由后端兜底拒绝 */ })
})
onUnmounted(() => window.clearInterval(timer))

function switchMode(next: typeof mode.value) {
  if (loading.value || sendingSms.value) return
  Object.assign(accountForm, { userName: '', phone: next === 'reset' ? loginForm.phone : '',
    smsCode: '', inviteCode: linkedInvite, password: '', confirmPassword: '',
    role: studentRegistrationAllowed.value ? 'INDEPENDENT_STUDENT' : 'INDEPENDENT_TEACHER',
    email: '', idCard: '', subject: '', grade: '', address: '', birthday: '', gender: undefined })
  if (next === 'register') {
    draft.restore(inviteOverride)
    if (!studentRegistrationAllowed.value && accountForm.role === 'INDEPENDENT_STUDENT') {
      accountForm.role = 'INDEPENDENT_TEACHER'
    }
  }
  gradeStage.value = stageOfGrade(accountForm.grade)
  idCardError.value = ''
  loginForm.password = ''
  mode.value = next
}

const isFutureDate = (date: Date) => date.getTime() > Date.now()

/** 身份证号的行内错误提示；为空表示无错误。 */
const idCardError = ref('')

/**
 * 身份证号输入联动：只保留数字与校验位 X（统一大写），满 18 位且校验位正确时
 * 回填出生日期与性别，校验不通过时在字段下方直接给出错误。
 * @param value 输入框的原始字符串，可能含空格、小写 x 或非数字字符。
 * @returns 无返回值，副作用是改写 accountForm.idCard / birthday / gender 与 idCardError。
 */
function handleIdCardInput(value: string) {
  const idCard = value.replace(/[^0-9xX]/g, '').toUpperCase().slice(0, 18)
  accountForm.idCard = idCard
  idCardError.value = ''
  if (idCard.length !== 18) return
  const identity = identityFromIdCard(idCard)
  if (!identity) {
    idCardError.value = '身份证号格式或校验位不正确'
    return
  }
  accountForm.birthday = identity.birthday
  accountForm.gender = identity.gender
}

function validPhone(phone: string) {
  if (/^1[3-9][0-9]{9}$/.test(phone)) return true
  ElMessage.warning('请输入有效的 11 位手机号')
  return false
}

async function requestSms() {
  if (sendingSms.value || smsCountdown.value || !validPhone(accountForm.phone)) return
  sendingSms.value = true
  try {
    await sendSmsCode(accountForm.phone, mode.value === 'reset' ? 'reset' : 'register')
    clock.value = Date.now()
    nextSms.value = clock.value + 60000
    ElMessage.success(mode.value === 'reset' ? '若手机号已验证，验证码将发送到该号码' : '短信已发送')
  } catch { /* 请求层显示错误 */ }
  finally {
    sendingSms.value = false
  }
}

const handleLogin = async () => {
  if (loading.value) return
  loginError.value = ''
  if (!validPhone(loginForm.phone)) return
  if (!loginForm.password) { ElMessage.warning('请输入密码'); return }

  try {
    loading.value = true
    const account = await userStore.login(loginForm)
    if (!account) return
    const { tenantName } = account

    ElMessage.success(`登录成功，欢迎${tenantName ? '来到 ' + tenantName : '使用五彩石'}`)
    router.push('/')
  } catch (error) {
    loginError.value = error instanceof Error ? error.message : '登录未完成，请稍后重试。'
  }
  finally { loading.value = false }
}

async function submitAccountForm() {
  if (loading.value || sendingSms.value) return
  const reset = mode.value === 'reset'
  // 身份证先于手机号校验：避免用户刚填完身份证却看到手机号的提示，误以为身份证按手机号规则校验。
  if (!reset && accountForm.idCard && !validIdCard(accountForm.idCard)) {
    idCardError.value = '身份证号格式或校验位不正确'
    ElMessage.warning('身份证号格式不正确')
    return
  }
  if (!validPhone(accountForm.phone)) return
  if (mode.value === 'register' && !accountForm.userName) { ElMessage.warning('请输入姓名'); return }
  if ((mode.value === 'reset' || registrationNeedsSms.value) && !/^[0-9]{6}$/.test(accountForm.smsCode)) { ElMessage.warning('请输入 6 位短信验证码'); return }
  if (!validNewPassword(accountForm.password)) {
    ElMessage.warning(passwordHint)
    return
  }
  if (accountForm.password !== accountForm.confirmPassword) { ElMessage.warning('两次输入的密码不一致'); return }
  const { userName, phone, smsCode, password, role, inviteCode, email, idCard, subject, grade, address, birthday, gender } = accountForm
  if (!reset && !validEmail(email)) { ElMessage.warning('邮箱格式不正确'); return }
  const teacher = role === 'INDEPENDENT_TEACHER'
  if (!reset && teacher && !subject) { ElMessage.warning('请选择任教科目'); return }
  if (!reset && !teacher && !grade) { ElMessage.warning('请选择年级'); return }
  loading.value = true
  let completed = false
  try {
    if (reset) await resetPasswordBySms({ phone, code: smsCode, password })
    else await registerApi({ userName, phone, smsCode, password, role, email: email || undefined,
      idCard: idCard || undefined, subject: teacher ? subject : undefined,
      grade: teacher ? undefined : grade || undefined, address: address || undefined, birthday: birthday || undefined, gender,
      inviteCode: teacher ? undefined : inviteCode || undefined })
    if (!reset) draft.clear()
    ElMessage.success(reset ? '密码已更新，请重新登录' : '注册成功，请登录')
    completed = true
  } catch { /* 请求层显示错误 */ }
  finally { loading.value = false }
  if (completed) {
    loginForm.phone = phone
    switchMode('login')
  }
}
</script>

<template>
  <div class="login-container">
    <div class="login-box">
      <div class="title-box">
        <h1>五彩石</h1>
        <p>智能学习分析 SaaS 平台</p>
      </div>

      <el-alert v-if="notice" class="login-notice" :title="notice" type="warning" @close="notice = ''" />

      <template v-if="mode === 'login'">
        <el-form @submit.prevent="handleLogin">
          <el-form-item>
            <el-input v-model.trim="loginForm.phone" aria-label="手机号" placeholder="请输入手机号" inputmode="tel" maxlength="11" size="large" autocomplete="username" />
          </el-form-item>
          <el-form-item>
            <el-input v-model="loginForm.password" placeholder="请输入密码" autocomplete="current-password" type="password" show-password size="large" />
          </el-form-item>
          <el-alert v-if="loginError" :title="loginError" type="error" :closable="false" style="margin-bottom: 12px" />
          <el-button type="primary" size="large" style="width: 100%" :loading="loading" native-type="submit">登录</el-button>
        </el-form>
        <div class="bottom-action">
          <el-button link type="primary" @click="switchMode('register')">个人注册</el-button>
          <el-button link type="primary" @click="$router.push('/register')">机构注册</el-button>
          <el-button link type="primary" @click="switchMode('reset')">忘记密码</el-button>
        </div>
      </template>

      <template v-else>
        <h2>{{ mode === 'register' ? '注册账号' : '找回密码' }}</h2>
        <p v-if="mode === 'reset'" class="form-hint">验证码将发送到已验证的登录手机号。</p>
        <el-alert v-if="mode === 'register' && !studentRegistrationAllowed" class="login-notice" type="warning" :closable="false"
          title="学生端暂未开放使用，当前仅支持独立教师注册。" />
        <el-form @submit.prevent="submitAccountForm">
          <el-form-item v-if="mode === 'register'">
            <el-select v-model="accountForm.role" aria-label="注册身份" size="large" style="width: 100%">
              <el-option v-for="r in roleOptions" :key="r.value" :label="r.label" :value="r.value" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="mode === 'register' && accountForm.role === 'INDEPENDENT_STUDENT'">
            <el-input v-model.trim="accountForm.inviteCode" aria-label="机构邀请码" placeholder="机构邀请码（选填）" maxlength="12" size="large" clearable @blur="confirmInvite" />
            <span v-if="invitePreview" role="status">
              {{ invitePreview.mode === 'DEEP' ? '注册后加入 ' : '推荐机构 ' }}{{ invitePreview.institution }}
            </span>
            <span v-else class="form-hint">没有邀请码可直接注册个人账号。</span>
          </el-form-item>
          <el-form-item v-if="mode === 'register'"><el-input v-model.trim="accountForm.userName" aria-label="姓名" placeholder="姓名" autocomplete="name" maxlength="64" size="large" clearable /></el-form-item>
          <template v-if="mode === 'register'">
            <el-form-item><el-input v-model.trim="accountForm.email" type="email" maxlength="100" placeholder="邮箱（选填）" autocomplete="email" size="large" /></el-form-item>
            <el-form-item v-if="accountForm.role === 'INDEPENDENT_TEACHER'">
              <el-select v-model="accountForm.subject" placeholder="选择任教科目" aria-label="任教科目" size="large">
                <el-option v-for="subject in schoolSubjects" :key="subject" :label="subject" :value="subject" />
              </el-select>
            </el-form-item>
            <el-form-item v-else>
              <div style="display:flex;gap:8px;width:100%">
                <el-select v-model="gradeStage" aria-label="学段" placeholder="学段（必选）" style="flex:1" size="large" @change="accountForm.grade = ''">
                  <el-option v-for="item in schoolStages" :key="item.stage" :label="item.stage" :value="item.stage" />
                </el-select>
                <el-select v-model="accountForm.grade" aria-label="年级" :placeholder="gradeStage ? '年级（必选）' : '请先选学段'" :disabled="!gradeStage" style="flex:1" size="large">
                  <el-option v-for="grade in gradeOptions" :key="grade" :label="grade" :value="grade" />
                </el-select>
              </div>
            </el-form-item>
            <el-form-item :error="idCardError">
              <el-input :model-value="accountForm.idCard" aria-label="身份证号" maxlength="18" size="large"
                placeholder="身份证号（选填，填后自动带出出生日期与性别）" autocomplete="off" @input="handleIdCardInput" />
            </el-form-item>
            <el-form-item>
              <el-select v-model="accountForm.gender" aria-label="性别" placeholder="性别（选填）" size="large" clearable>
                <el-option label="男" :value="1" />
                <el-option label="女" :value="2" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-date-picker v-model="accountForm.birthday" type="date" value-format="YYYY-MM-DD" size="large" style="width:100%"
                aria-label="出生日期" placeholder="出生日期（选填）" :disabled-date="isFutureDate" />
            </el-form-item>
            <el-form-item>
              <el-input v-model.trim="accountForm.address" aria-label="地址" maxlength="255" placeholder="地址（选填）" autocomplete="street-address" size="large" />
            </el-form-item>
          </template>
          <el-form-item><el-input v-model.trim="accountForm.phone" aria-label="手机号" placeholder="登录手机号" autocomplete="tel-national" inputmode="tel" maxlength="11" size="large" clearable /></el-form-item>
          <el-form-item v-if="mode === 'reset' || registrationNeedsSms">
            <el-input v-model.trim="accountForm.smsCode" aria-label="短信验证码" placeholder="6 位短信验证码" autocomplete="one-time-code" inputmode="numeric" maxlength="6" size="large">
              <template #append>
                <el-button :loading="sendingSms" :disabled="smsCountdown > 0 || loading" @click="requestSms">{{ smsCountdown ? smsCountdown + ' 秒后重发' : '发送短信' }}</el-button>
              </template>
            </el-input>
          </el-form-item>
          <el-form-item><el-input v-model="accountForm.password" aria-label="新密码" placeholder="新密码（至少 12 个字符）" type="password" show-password size="large" autocomplete="new-password" /></el-form-item>
          <el-form-item><el-input v-model="accountForm.confirmPassword" aria-label="确认密码" placeholder="确认密码" type="password" show-password size="large" autocomplete="new-password" /></el-form-item>
          <el-button type="primary" size="large" style="width: 100%" :loading="loading" :disabled="sendingSms" native-type="submit">
            {{ mode === 'register' ? '注册' : '重置密码' }}
          </el-button>
        </el-form>
        <div class="bottom-action">
          <el-button link type="primary" @click="switchMode('login')">返回登录</el-button>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped lang="scss">
.form-hint { color: var(--el-text-color-secondary); margin-bottom: 16px; }
.login-container { display: flex; justify-content: center; align-items: center; min-height: 100vh; background: linear-gradient(135deg, #667eea 0%, #764ba2 100%); }
.login-box { box-sizing: border-box; width: min(500px, 94vw); padding: 40px; background: #fff; border-radius: 12px; box-shadow: 0 20px 60px rgba(0, 0, 0, 0.15); }
.login-notice { margin-bottom: 14px; }
.title-box { text-align: center; margin-bottom: 30px; h1 { font-size: 28px; color: #303133; margin: 0 0 8px 0; } p { font-size: 14px; color: #909399; margin: 0; } }
.bottom-action { text-align: center; margin-top: 16px; font-size: 14px; color: #909399; }
</style>