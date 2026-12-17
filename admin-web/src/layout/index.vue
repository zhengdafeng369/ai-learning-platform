<script setup lang="ts">
import { ref, computed, reactive, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { ElMessage } from 'element-plus'
import LayoutAside from './components/LayoutAside.vue'
import LayoutHeader from './components/LayoutHeader.vue'
import { useLayoutNavigation } from '@/composables/useLayoutNavigation'
import { changePassword, logoutApi, readMyAvatar, saveMyAvatar, loginPhoneStatus, sendLoginPhoneCode, touchSession, verifyLoginPhone } from '@/api/user'
import { identityFromIdCard, validIdCard } from '@/utils/registration'
import { IDLE_TIMEOUT_MS, idleExpired, startIdleWatcher } from '@/utils/idleSession'
import { setLoginNotice } from '@/utils/loginNotice'
import { useUserStore } from '@/stores/modules/user'
import { currentAccess, publishNotice, readNotice, systemNotices, updateMyProfile, type AccessState, type SystemNotice } from '@/api/billing'

const route = useRoute()
const router = useRouter()
const permissionStore = usePermissionStore()
const user = useUserStore()

const { isCollapse, mobileMenuOpen, menuList, activeMenu, canGoBack, canGoForward, breadcrumbs, toggleNavigation } = useLayoutNavigation()

const userName = computed(() => user.userInfo?.userName || localStorage.getItem('userName') || '个人中心')
const profileRole = computed(() => {
  const { role, userType } = user.userInfo ?? {}
  if (role === 'SUPER_ADMIN') return '超级管理员'
  if (['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(role || '')) return '机构管理员'
  if (role === 'TEACHER') return userType?.startsWith('INDEPENDENT') ? '独立教师' : '机构教师'
  if (role === 'STUDENT') return userType?.startsWith('INDEPENDENT') ? '独立学生' : '机构学生'
  return role || '未设置'
})

const platformPublisher = computed(() => user.userInfo?.role === 'SUPER_ADMIN')
const canPublish = computed(() => platformPublisher.value || (['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(user.userInfo?.role || '') && permissionStore.effective.publishNotices))
const profileVisible = ref(false)
const profile = reactive({ phone: '', email: '', address: '', gender: undefined as number | undefined, birthday: '', idCard: '' })
const cardIdentity = computed(() => identityFromIdCard(profile.idCard))
const profileGender = computed({
  get: () => cardIdentity.value?.gender ?? profile.gender,
  set: value => { profile.gender = value },
})
const profileBirthday = computed({
  get: () => cardIdentity.value?.birthday ?? profile.birthday,
  set: value => { profile.birthday = value },
})
const canFillIdentity = computed(() => ['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(user.userInfo?.role || ''))
const invalidProfileDate = (date: Date) => Number.isNaN(date.getTime()) || date.getFullYear() < 1800 || date.getTime() > Date.now()
const avatar = ref('')
const avatarBusy = ref(false)
let avatarRevision = 0

async function updateAvatar(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || avatarBusy.value) return
  // 与后端 UploadImage 的 5 MB 上限一致，超限直接提示，避免上传后才报错。
  if (file.size > 5 * 1024 * 1024) { ElMessage.warning('头像图片不能超过 5 MB'); return }
  const token = localStorage.getItem('token')
  avatarRevision++
  avatarBusy.value = true
  try {
    const response = await saveMyAvatar(file)
    if (localStorage.getItem('token') === token) avatar.value = response.data
    ElMessage.success('头像已更新')
  } catch { /* The request handler displays the error. */ }
  finally { avatarBusy.value = false }
}

const verifiedLoginPhone = ref<boolean>()
const phoneDialog = ref(false)
const phoneBusy = ref(false)
const phoneChange = reactive({ phone: '', password: '', code: '' })

function openPhoneDialog() {
  Object.assign(phoneChange, { phone: user.userInfo?.phone || '', password: '', code: '' })
  phoneDialog.value = true
}

async function submitPhone(verify: boolean) {
  if (phoneBusy.value) return
  if (!/^1[3-9][0-9]{9}$/.test(phoneChange.phone) || !phoneChange.password) {
    ElMessage.warning('请输入有效手机号和当前密码')
    return
  }
  if (verify && !/^[0-9]{6}$/.test(phoneChange.code)) {
    ElMessage.warning('请输入 6 位短信验证码')
    return
  }
  phoneBusy.value = true
  try {
    const { phone, password, code } = phoneChange
    if (verify) {
      await verifyLoginPhone({ phone, password, code })
      if (user.userInfo) user.userInfo.phone = phone
      profile.phone = phone
      phoneDialog.value = false
      verifiedLoginPhone.value = (await loginPhoneStatus()).data
      ElMessage.success(verifiedLoginPhone.value ? '登录手机号已验证' : '登录手机号已保存，尚未通过短信验证')
    } else {
      await sendLoginPhoneCode({ phone, password })
      ElMessage.success('短信已发送')
    }
  } catch { /* 请求层显示错误 */ }
  finally { phoneBusy.value = false }
}

const savingProfile = ref(false)
const noticeVisible = ref(false)
const noticeList = ref<SystemNotice[]>([])
const unread = computed(() => noticeList.value.filter(item => !item.read).length)
const publishVisible = ref(false)
const publishing = ref(false)
const noticeDraft = reactive({ title: '', body: '', audience: 'ALL' })
let noticeTimer: number | undefined

async function loadNotices() {
  try { noticeList.value = (await systemNotices()).data } catch { /* API errors are shown by the request layer. */ }
}

async function openNotice(notice: SystemNotice) {
  if (!notice.read) {
    try {
      await readNotice(notice.id)
      notice.read = true
    } catch { /* Keep unread on failure. */ }
  }
}

/** 点击「去查看」：先标记已读，再关闭抽屉并跳到通知指定的前端路由。 */
async function openNoticeLink(notice: SystemNotice) {
  await openNotice(notice)
  if (!notice.linkUrl) return
  noticeVisible.value = false
  await router.push(notice.linkUrl)
}

async function sendNotice() {
  if (!noticeDraft.title.trim() || !noticeDraft.body.trim()) return
  publishing.value = true
  try {
    await publishNotice(noticeDraft)
    publishVisible.value = false
    Object.assign(noticeDraft, { title: '', body: '', audience: 'ALL' })
    ElMessage.success('通知已发布')
    await loadNotices()
  } catch { /* API errors are shown by the request layer. */ }
  finally { publishing.value = false }
}

async function saveProfile() {
  if (savingProfile.value) return
  if (canFillIdentity.value && !validIdCard(profile.idCard)) {
    ElMessage.warning('身份证号码的出生日期或校验位不正确')
    return
  }
  savingProfile.value = true
  try {
    await updateMyProfile({ email: profile.email, address: profile.address,
      ...(canFillIdentity.value ? { gender: profileGender.value, birthday: profileBirthday.value || undefined,
        idCard: profile.idCard || undefined } : {}) })
    profile.idCard = ''
    await user.getUserInfo()
    profileVisible.value = false
    ElMessage.success('个人资料已保存')
  } catch { /* API errors are shown by the request layer. */ }
  finally { savingProfile.value = false }
}

const membership = ref<AccessState>()
watch(() => route.path, (_current, previous) => {
  if (previous === '/finance/access') void refreshMembership()
})
async function refreshMembership() {
  try {
    const { data } = await currentAccess()
    membership.value = data
  } catch { /* API errors are shown by the request layer. */ }
}

function refreshOnSessionChange(event: StorageEvent) {
  if (event.storageArea === localStorage && (event.key === 'token' || event.key === null)
      && (localStorage.getItem('token') || '') !== user.token) window.location.reload()
}

function reloadOnSessionChange(event: StorageEvent) {
  if ((event.key === 'token' || event.key === null) && localStorage.getItem('token') !== user.token) {
    window.location.reload()
  }
}

/**
 * 闲置自动退出：先吊销服务端会话，再清本地登录态并回登录页。
 * 服务端会话可能已经失效，登出接口失败不影响本地清理。
 */
let stopIdleWatcher: (() => void) | undefined
let idleLoggingOut = false
async function logoutForIdle() {
  if (idleLoggingOut) return
  idleLoggingOut = true
  stopIdleWatcher?.()
  stopIdleWatcher = undefined
  try { await logoutApi() } catch { /* 会话已失效时照常清理本地状态 */ }
  user.logout()
  // 登录页展示退出原因，替代一闪而过的全局提示。
  setLoginNotice(`超过 ${IDLE_TIMEOUT_MS / 60000} 分钟未操作，已自动退出登录`)
  await router.push('/login')
}

onMounted(async () => {
  // 先判断离开期间（关标签页、休眠、切走）是否已闲置超时，再开始监听本次会话的活动。
  if (idleExpired()) {
    void logoutForIdle()
    return
  }
  stopIdleWatcher = startIdleWatcher(() => { void logoutForIdle() }, IDLE_TIMEOUT_MS, () => {
    // 只有真实操作才向服务端续期，后台轮询不带这个心跳，会话闲置 30 分钟后 token 就会失效。
    void touchSession().catch(() => {})
  })
  void touchSession().catch(() => {})
  window.addEventListener('storage', reloadOnSessionChange)
  window.addEventListener('storage', refreshOnSessionChange)
  window.addEventListener('billing-access-restricted', refreshMembership)
  const token = localStorage.getItem('token')
  const revision = avatarRevision
  void readMyAvatar().then(response => {
    if (localStorage.getItem('token') === token && revision === avatarRevision) avatar.value = response.data
  }).catch(() => {})

  void loadNotices()
  void loginPhoneStatus().then(result => { verifiedLoginPhone.value = result.data }).catch(() => {})
  noticeTimer = window.setInterval(loadNotices, 60000)
  await refreshMembership()
})
onUnmounted(() => {
  stopIdleWatcher?.()
  window.removeEventListener('storage', reloadOnSessionChange)
  window.clearInterval(noticeTimer)
  window.removeEventListener('storage', refreshOnSessionChange)
  window.removeEventListener('billing-access-restricted', refreshMembership)
})

// 修改密码
const passwordVisible = ref(false)
const changing = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const handleCommand = async (command: string) => {
  if (command === 'logout') {
    const sessionToken = localStorage.getItem('token')
    try {
      await logoutApi()
    } catch {
      // The request layer handles the transport error.
    } finally {
      if (localStorage.getItem('token') === sessionToken) {
        user.logout()
        await router.push('/login')
      }
    }
  } else if (command === 'profile') {
    const sessionToken = user.token
    try { await user.getUserInfo() } catch { return }
    if (user.token !== sessionToken || !user.userInfo) return
    const birthday = user.userInfo.birthday
    const rawGender = user.userInfo.gender
    const gender = rawGender == null || rawGender === '' ? undefined : Number(rawGender)
    Object.assign(profile, {
      phone: user.userInfo?.phone || '', email: user.userInfo?.email || '', address: user.userInfo?.address || '',
      gender: gender === 0 || gender === 1 || gender === 2 ? gender : undefined, birthday: birthday && !invalidProfileDate(new Date(birthday + 'T00:00:00')) ? birthday : '', idCard: ''
    })
    profileVisible.value = true
  } else if (command === 'access') {
    await router.push('/finance/access')
  } else if (command === 'loginPhone') {
    openPhoneDialog()
  } else if (command === 'changePassword') {
    Object.assign(passwordForm, { oldPassword: '', newPassword: '', confirmPassword: '' })
    passwordVisible.value = true
  }
}

const handleChangePassword = async () => {
  if (!passwordForm.oldPassword) { ElMessage.warning('请输入旧密码'); return }
  if (!passwordForm.newPassword) { ElMessage.warning('请输入新密码'); return }
  if (passwordForm.newPassword.length < 6) { ElMessage.warning('新密码至少6位'); return }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) { ElMessage.warning('两次密码不一致'); return }

  changing.value = true
  const sessionToken = localStorage.getItem('token')
  try {
    await changePassword(passwordForm.oldPassword, passwordForm.newPassword)
    if (localStorage.getItem('token') !== sessionToken) return
    ElMessage.success('密码修改成功，请重新登录')
    passwordVisible.value = false
    user.logout()
    router.push('/login')
  } catch (e: any) {
    if (localStorage.getItem('token') === sessionToken) ElMessage.error(e?.message || '修改失败')
  } finally { changing.value = false }
}
</script>

<template>
  <el-container class="layout-container">
    <!-- 侧边栏 -->
    <LayoutAside :is-collapse="isCollapse" :mobile-open="mobileMenuOpen" :active-menu="activeMenu"
      :menu-list="menuList" @close="mobileMenuOpen = false" />

    <button v-if="mobileMenuOpen" class="mobile-menu-backdrop" aria-label="关闭导航" @click="mobileMenuOpen = false" />
    <el-container class="layout-main" direction="vertical">
      <LayoutHeader :is-collapse="isCollapse" :can-go-back="canGoBack" :can-go-forward="canGoForward"
        :breadcrumbs="breadcrumbs" :unread="unread" :avatar="avatar" :user-name="userName"
        @toggle="toggleNavigation" @notices="noticeVisible = true; loadNotices()" @command="handleCommand" />

      <el-main class="layout-content">
        <el-alert v-if="verifiedLoginPhone === false" class="access-mode" type="info" :closable="false" title="登录手机号尚未验证">
          <el-button link type="primary" @click="openPhoneDialog">验证手机号</el-button>
        </el-alert>
        <el-alert v-if="permissionStore.effective.readOnlyPages.includes(route.path)" title="当前角色仅有查看权限" type="info" :closable="false" class="access-mode" />
        <el-alert v-if="membership?.canViewHistory && !membership.allowed" type="warning" :closable="false"
          title="当前可查看历史记录，上传批改和其他消耗功能需续费后使用">
          <el-button link type="primary" @click="router.push('/finance/access')">查看续费方式</el-button>
        </el-alert>
        <router-view v-slot="{ Component }">
          <keep-alive :key="user.token"><component :is="Component" /></keep-alive>
        </router-view>
      </el-main>
    </el-container>

    <el-dialog v-model="phoneDialog" title="验证或更换登录手机号" width="min(460px, 94vw)"
      @closed="phoneChange.password = ''; phoneChange.code = ''">
      <el-form label-position="top" @submit.prevent="submitPhone(true)">
        <el-form-item label="登录手机号"><el-input v-model.trim="phoneChange.phone" inputmode="tel" maxlength="11" /></el-form-item>
        <el-form-item label="当前密码"><el-input v-model="phoneChange.password" type="password" autocomplete="current-password" show-password /></el-form-item>
        <el-form-item label="短信验证码">
          <el-input v-model.trim="phoneChange.code" inputmode="numeric" maxlength="6" autocomplete="one-time-code">
            <template #append><el-button :disabled="phoneBusy" @click="submitPhone(false)">发送短信</el-button></template>
          </el-input>
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="phoneBusy">确认验证</el-button>
      </el-form>
    </el-dialog>

    <el-dialog v-model="profileVisible" title="个人资料" width="min(460px, 94vw)" @closed="profile.idCard = ''">
      <el-form label-width="78px">
        <el-form-item label="头像">
          <div class="profile-avatar">
            <img v-if="avatar" class="user-avatar" :src="avatar" alt="当前头像" />
            <span v-else class="user-avatar" aria-hidden="true">{{ userName.slice(0, 1) }}</span>
            <input type="file" accept=".png,.jpg,.jpeg" aria-label="更新头像" :disabled="avatarBusy" @change="updateAvatar" />
          </div>
        </el-form-item>
        <el-form-item label="姓名">{{ userName }}</el-form-item>
        <el-form-item label="账号角色">{{ profileRole }}</el-form-item>
        <el-form-item v-if="user.userInfo?.role === 'STUDENT'" label="年级">{{ user.userInfo?.grade || '未设置' }}</el-form-item>
        <el-form-item v-if="user.userInfo?.tenantName" label="所属机构">{{ user.userInfo.tenantName }}</el-form-item>
        <el-form-item label="手机号">
          {{ profile.phone || '未设置' }}
          <el-button link type="primary" @click="openPhoneDialog">验证或更换</el-button>
        </el-form-item>
        <template v-if="canFillIdentity">
          <el-form-item label="身份证号">
            <el-input v-model.trim="profile.idCard" type="text" name="profile-government-id"
              maxlength="18" autocomplete="off" spellcheck="false"
              :placeholder="user.userInfo?.idCard || '补填或更新时输入'" />
          </el-form-item>
          <el-form-item label="性别">
            <el-select v-model="profileGender" :disabled="!!cardIdentity" placeholder="请选择" clearable>
              <el-option label="未知" :value="0" /><el-option label="男" :value="1" /><el-option label="女" :value="2" />
            </el-select>
          </el-form-item>
          <el-form-item label="出生日期">
            <el-date-picker v-model="profileBirthday" :disabled="!!cardIdentity" type="date" value-format="YYYY-MM-DD" :disabled-date="invalidProfileDate" :editable="false" />
          </el-form-item>
        </template>
        <el-form-item label="邮箱"><el-input v-model.trim="profile.email" maxlength="100" /></el-form-item>
        <el-form-item label="地址"><el-input v-model.trim="profile.address" maxlength="255" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="profileVisible = false">取消</el-button><el-button type="primary" :loading="savingProfile" @click="saveProfile">保存</el-button></template>
    </el-dialog>

    <el-drawer v-model="noticeVisible" title="系统通知" size="min(92vw, 480px)">
      <div class="notice-head">
        <span class="notice-sub">{{ unread ? `${unread} 条未读` : '全部已读' }}</span>
        <el-button v-if="canPublish" type="primary" @click="publishVisible = true">发布公告</el-button>
      </div>
      <el-empty v-if="!noticeList.length" description="暂无通知" />
      <ul v-else class="notice-list">
        <li v-for="notice in noticeList" :key="notice.id" class="notice-item" :class="{ 'is-unread': !notice.read }">
          <div class="notice-title">
            <span class="notice-dot" :class="{ 'is-hidden': notice.read }" />
            <span class="notice-title-text">{{ notice.title }}</span>
            <time class="notice-time">{{ notice.createdAt.replace('T', ' ') }}</time>
          </div>
          <p class="notice-body">{{ notice.body }}</p>
          <div v-if="notice.linkUrl || !notice.read" class="notice-actions">
            <el-button v-if="notice.linkUrl" link type="primary" @click="openNoticeLink(notice)">去查看</el-button>
            <el-button v-if="!notice.read" link @click="openNotice(notice)">标为已读</el-button>
          </div>
        </li>
      </ul>
    </el-drawer>

    <el-dialog v-model="publishVisible" :title="platformPublisher ? '发布平台公告' : '发布机构公告'" width="500px">
      <el-form label-width="85px">
        <el-form-item label="接收群体"><el-select v-model="noticeDraft.audience">
          <el-option :label="platformPublisher ? '所有用户' : '本机构全部成员'" value="ALL" /><el-option label="教师" value="TEACHER" />
          <el-option label="学生" value="STUDENT" /><el-option label="机构管理员" value="ADMIN" />
        </el-select></el-form-item>
        <el-form-item label="标题" required><el-input v-model="noticeDraft.title" maxlength="100" /></el-form-item>
        <el-form-item label="内容" required><el-input v-model="noticeDraft.body" type="textarea" :rows="6" maxlength="10000" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="publishVisible = false">取消</el-button><el-button type="primary" :loading="publishing" @click="sendNotice">发布</el-button></template>
    </el-dialog>
    <!-- 修改密码弹窗 -->
    <el-dialog v-model="passwordVisible" title="修改密码" width="400px" :close-on-click-modal="false">
      <el-form :model="passwordForm" label-width="80px">
        <el-form-item label="旧密码" required>
          <el-input v-model="passwordForm.oldPassword" type="password" show-password placeholder="请输入旧密码" />
        </el-form-item>
        <el-form-item label="新密码" required>
          <el-input v-model="passwordForm.newPassword" type="password" show-password placeholder="至少6位" />
        </el-form-item>
        <el-form-item label="确认密码" required>
          <el-input v-model="passwordForm.confirmPassword" type="password" show-password placeholder="再次输入" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordVisible = false">取消</el-button>
        <el-button type="primary" :loading="changing" @click="handleChangePassword">确认修改</el-button>
      </template>
    </el-dialog>
  </el-container>
</template>

<style scoped lang="scss">
.layout-container { height: 100vh; height: 100dvh; overflow: hidden; }
.layout-main { flex-direction: column; min-width: 0; }
.profile-avatar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; min-width: 0; }
.profile-avatar .user-avatar { width: 52px; height: 52px; }
.profile-avatar input { max-width: 100%; }
.user-avatar {
  object-fit: cover;
  display: grid; place-items: center; width: 32px; height: 32px; border-radius: 10px;
  background: #e3f1e8; color: #225744;
}
.layout-content { background: var(--workspace-bg); padding: clamp(14px, 2.8vw, 36px); min-width: 0; overflow: auto; }
.access-mode { margin-bottom: 14px; }
.notice-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.notice-sub { color: var(--el-text-color-secondary); font-size: 13px; }
.notice-list { display: grid; gap: 10px; margin: 0; padding: 0; list-style: none; }
.notice-item { padding: 12px 14px; border: 1px solid #e4ebe6; border-radius: 10px; background: #fff; }
.notice-item.is-unread { border-color: #cfe6d9; background: #f3faf5; }
.notice-title { display: flex; align-items: center; gap: 8px; }
.notice-dot { flex: none; width: 6px; height: 6px; border-radius: 50%; background: var(--el-color-danger); }
.notice-dot.is-hidden { visibility: hidden; }
.notice-title-text { min-width: 0; font-weight: 600; overflow-wrap: anywhere; }
.notice-time { flex: none; margin-left: auto; font-size: 12px; color: var(--el-text-color-secondary); white-space: nowrap; }
.notice-body { margin: 8px 0 0; color: var(--el-text-color-regular); line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere; }
.notice-actions { display: flex; align-items: center; gap: 12px; margin-top: 8px; }
.notice-actions .el-button + .el-button { margin-left: 0; }
@media (max-width: 480px) {
  .notice-title { flex-wrap: wrap; }
  .notice-time { margin-left: 14px; }
}
.mobile-menu-backdrop { display: none; }
@media (max-width: 720px) {
  .mobile-menu-backdrop {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 1000;
    border: 0;
    background: rgb(15 23 42 / 35%);
  }
}
</style>
