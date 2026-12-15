<script setup lang="ts">
import { ref, computed, reactive, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter, type RouteLocationRaw } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { ElMessage } from 'element-plus'
import {
  ArrowDown, ArrowLeft, ArrowRight, Bell, Calendar, ChatLineSquare, DataAnalysis, Document, DocumentChecked, Edit,
  Expand, Fold, Folder, Grid, HomeFilled, InfoFilled, List, MagicStick, Menu, Money, Monitor, Notebook,
  OfficeBuilding, Present, School, SetUp, Setting, Timer, Tools, Upload, User, UserFilled, Wallet
} from '@element-plus/icons-vue'

const menuIcons = {
  Calendar, ChatLineSquare, DataAnalysis, Document, DocumentChecked, Edit, Folder, Grid, HomeFilled, InfoFilled,
  List, MagicStick, Menu, Money, Monitor, Notebook, OfficeBuilding, Present, School, SetUp, Setting,
  Timer, Tools, Upload, User, UserFilled, Wallet
}

function menuIcon(name?: string) {
  return menuIcons[name as keyof typeof menuIcons] || Menu
}
import { changePassword, logoutApi, readMyAvatar, saveMyAvatar, loginPhoneStatus, sendLoginPhoneCode, verifyLoginPhone } from '@/api/user'
import { identityFromIdCard, validIdCard } from '@/utils/registration'
import { useUserStore } from '@/stores/modules/user'
import { currentAccess, publishNotice, readNotice, systemNotices, updateMyProfile, type AccessState, type SystemNotice } from '@/api/billing'

const route = useRoute()
const router = useRouter()
const permissionStore = usePermissionStore()
const user = useUserStore()

const isCollapse = ref(false)
const mobileMenuOpen = ref(false)
const menuList = computed(() => permissionStore.menuList)
const studentReport = computed(() => route.name === 'ReportParent' || route.name === 'ReportStudent')
const detailParent = computed(() => {
  if (studentReport.value) return '/student/list'
  if (route.name === 'ExamUpload' && route.query.from === 'ExamRecord') return '/exam/record'
  if (route.name === 'EduPlan') return '/edu/class'
  if (route.name === 'CourseRecord' && route.query.from === 'teacher-list') return '/teacher/list'
  return ''
})
const activeMenu = computed(() => detailParent.value || route.path)
const canGoBack = computed(() => Boolean(route.fullPath && router.options.history.state.back))
const canGoForward = computed(() => Boolean(route.fullPath && router.options.history.state.forward))
type Crumb = { label: string; to: RouteLocationRaw }
const breadcrumbs = computed<Crumb[]>(() => {
  const result: Crumb[] = [{ label: '首页', to: '/' }]
  const studentRecords = route.query.from === 'student-list' && (route.name === 'ExamRecord' || route.name === 'ExamResult')
  const path = studentRecords ? '/student/list' : activeMenu.value
  const group = menuList.value.find(item => item.children?.some(child => child.path === path))
  if (group) result.push({ label: group.meta.title, to: group.path })
  if (studentRecords) {
    result.push({ label: '学生列表', to: { name: 'StudentList' } })
    if (route.name === 'ExamResult') result.push({ label: '批改记录', to: { name: 'ExamRecord',
      query: { studentId: route.query.studentId, from: 'student-list' } } })
  } else if (detailParent.value) {
    const parent = group?.children?.find(item => item.path === path) ?? menuList.value.find(item => item.path === path)
    if (parent) result.push({ label: parent.meta.title, to: parent.path })
  } else if (route.name === 'ExamResult') {
    const source = route.query.from
    if (source === 'ReportStudent' && typeof route.query.studentId === 'string') {
      result.push({ label: '学生列表', to: { name: 'StudentList' } },
        { label: '学生侧写', to: { name: 'ReportStudent', query: { studentId: route.query.studentId } } })
    } else if (source === 'ReportMine') {
      result.push({ label: '我的学情报告', to: { name: 'ReportMine' } })
    } else {
      const entries = menuList.value.flatMap(item => item.children ?? [item])
      const records = entries.find(item => item.path === '/exam/record')
        ?? entries.find(item => item.path === '/exam/correct')
      if (records) result.push({ label: records.meta.title, to: { path: records.path, query: { studentId: route.query.studentId } } })
    }
  } else if (route.name === 'FinanceAccess' && !group && menuList.value.some(item => item.path === '/finance')) {
    result.push({ label: '收费管理', to: '/finance' })
  }
  const currentTitle = route.meta.navigationGroup
    ? menuList.value.find(item => item.path === route.path)?.meta.title
    : (menuList.value.flatMap(item => item.children ?? [item]).find(item => item.path === route.path)?.meta.title ?? route.meta.title)
  if (typeof currentTitle === 'string') result.push({ label: currentTitle, to: route.fullPath })
  return result
})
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

function handleNoticeChange(value: unknown) {
  const notice = noticeList.value.find(item => item.id === value)
  if (notice) void openNotice(notice)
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

onMounted(async () => {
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
  window.removeEventListener('storage', reloadOnSessionChange)
  window.clearInterval(noticeTimer)
  window.removeEventListener('storage', refreshOnSessionChange)
  window.removeEventListener('billing-access-restricted', refreshMembership)
})

function toggleNavigation() {
  if (window.matchMedia('(max-width: 720px)').matches) {
    mobileMenuOpen.value = !mobileMenuOpen.value
    if (mobileMenuOpen.value) isCollapse.value = false
  } else {
    isCollapse.value = !isCollapse.value
  }
}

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
    <el-aside :width="isCollapse ? '64px' : '220px'" class="layout-aside" :class="{ 'mobile-open': mobileMenuOpen }">
      <router-link to="/" class="brand" aria-label="五彩石首页" @click="mobileMenuOpen = false">
        <span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i><i></i></span>
        <span v-if="!isCollapse">五彩石</span>
      </router-link>
      <el-scrollbar>
        <el-menu :default-active="activeMenu" :collapse="isCollapse" :collapse-transition="false" router @select="mobileMenuOpen = false">
          <template v-for="menu in menuList" :key="menu.path">
            <el-menu-item v-if="!menu.children" :index="menu.path">
              <el-icon aria-hidden="true"><component :is="menuIcon(menu.meta.icon)" /></el-icon>
              <template #title>{{ menu.meta.title }}</template>
            </el-menu-item>
            <el-sub-menu v-else :index="menu.path">
              <template #title>
                <el-icon aria-hidden="true"><component :is="menuIcon(menu.meta.icon)" /></el-icon>
                <span>{{ menu.meta.title }}</span>
              </template>
              <el-menu-item v-for="child in menu.children" :key="child.path" :index="child.path">
                <el-icon aria-hidden="true"><component :is="menuIcon(child.meta.icon)" /></el-icon>
                <template #title>{{ child.meta.title }}</template>
              </el-menu-item>
            </el-sub-menu>
          </template>
        </el-menu>
      </el-scrollbar>
    </el-aside>

    <button v-if="mobileMenuOpen" class="mobile-menu-backdrop" aria-label="关闭导航" @click="mobileMenuOpen = false" />
    <el-container class="layout-main">
      <el-header class="layout-header">
        <div class="header-left">
          <button type="button" class="navigation-toggle" aria-label="切换导航"
                  @click="toggleNavigation">
            <el-icon :size="20"><Fold v-if="!isCollapse" /><Expand v-else /></el-icon>
          </button>
          <div class="history-controls">
            <el-button :icon="ArrowLeft" text aria-label="后退" :disabled="!canGoBack" @click="router.back()" />
            <el-button :icon="ArrowRight" text aria-label="前进" :disabled="!canGoForward" @click="router.forward()" />
          </div>
          <nav aria-label="当前位置">
            <ol class="navigation-breadcrumb">
              <li v-for="(crumb, index) in breadcrumbs" :key="index">
                <span v-if="index" aria-hidden="true">/</span>
                <router-link :to="crumb.to" :aria-current="index === breadcrumbs.length - 1 ? 'page' : undefined">{{ crumb.label }}</router-link>
              </li>
            </ol>
          </nav>
        </div>
        <div class="header-right">
          <el-badge :value="unread" :hidden="!unread" :max="99">
            <el-button :icon="Bell" circle aria-label="系统通知" @click="noticeVisible = true; loadNotices()" />
          </el-badge>
          <el-dropdown @command="handleCommand">
            <span class="user-name" :aria-label="userName">
              <img v-if="avatar" class="user-avatar" :src="avatar" alt="" />
              <span v-else class="user-avatar" aria-hidden="true">{{ userName.slice(0, 1) }}</span>
              <span class="user-label">{{ userName }}</span><el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">个人资料</el-dropdown-item>
                <el-dropdown-item command="access">使用权限</el-dropdown-item>
                <el-dropdown-item command="changePassword">修改密码</el-dropdown-item>
                <el-dropdown-item command="loginPhone">验证或更换登录手机号</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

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
      <el-button v-if="canPublish" type="primary" @click="publishVisible = true">发布公告</el-button>
      <el-empty v-if="!noticeList.length" description="暂无通知" />
      <el-collapse v-else accordion @change="handleNoticeChange">
        <el-collapse-item v-for="notice in noticeList" :key="notice.id" :name="notice.id">
          <template #title><el-badge is-dot :hidden="notice.read" style="margin-right: 12px">{{ notice.title }}</el-badge></template>
          <time>{{ notice.createdAt.replace('T', ' ') }}</time>
          <p style="white-space: pre-wrap; overflow-wrap: anywhere">{{ notice.body }}</p>
        </el-collapse-item>
      </el-collapse>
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
.layout-aside {
  display: flex;
  flex-direction: column;
  background: #162d29;
  transition: width 0.2s ease;
}
.brand {
  display: flex; align-items: center; gap: 12px; min-height: 76px;
  padding-inline: 17px; color: #f6faf6; text-decoration: none; white-space: nowrap;
  font-size: 19px; font-weight: 700; letter-spacing: .08em;
}
.brand-mark {
  flex: 0 0 30px; height: 30px; display: grid; grid-template-columns: repeat(2, 1fr);
  gap: 3px; transform: rotate(-8deg);
}
.brand-mark i { background: #91d6ae; border-radius: 5px 5px 2px 5px; }
.brand-mark i:nth-child(2) { background: #ebbd80; border-radius: 5px 5px 5px 2px; }
.brand-mark i:nth-child(3) { background: #6ba698; border-radius: 5px 2px 5px 5px; }
.brand-mark i:nth-child(4) { background: #bdc9ed; border-radius: 2px 5px 5px 5px; }
.layout-aside :deep(.el-scrollbar) { flex: 1; min-height: 0; }
.layout-aside :deep(.el-menu) {
  --el-menu-bg-color: #162d29;
  --el-menu-text-color: #c4d6ce;
  --el-menu-hover-bg-color: #223e36;
  --el-menu-active-color: #e2f4e9;
  --el-menu-item-height: 43px;
  border: 0;
}
.layout-aside :deep(.el-menu-item), .layout-aside :deep(.el-sub-menu__title) {
  border-radius: 9px; margin: 4px 8px;
}
.layout-aside :deep(.el-menu-item.is-active) { background: #315548; font-weight: 650; }
.layout-aside :deep(.el-menu--collapse .el-menu-item),
.layout-aside :deep(.el-menu--collapse .el-sub-menu__title) { margin-inline: 0; }
.layout-main { flex-direction: column; min-width: 0; }
.layout-header {
  --el-header-height: 64px;
  background: #fff; border-bottom: 1px solid #e3eae5; display: flex;
  justify-content: space-between; align-items: center; padding: 0 24px; gap: 10px;
}
.header-left, .header-right, .user-name { display: flex; align-items: center; gap: 12px; }
.header-right { flex-shrink: 0; }
.user-name { cursor: pointer; gap: 8px; font-weight: 600; }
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
.navigation-toggle {
  display: grid;
  place-items: center;
  padding: 4px;
  border: 0;
  background: transparent;
  color: var(--el-text-color-primary);
  cursor: pointer;
}
.mobile-menu-backdrop { display: none; }
@media (max-width: 720px) {
  .layout-aside {
    display: none;
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 1001;
    width: 220px !important;
    overflow: auto;
  }
  .layout-aside.mobile-open { display: flex; }
  .user-label { display: none; }
  .mobile-menu-backdrop {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 1000;
    border: 0;
    background: rgb(15 23 42 / 35%);
  }
  .layout-main .layout-header { padding-inline: 12px; }
  .layout-main .layout-header .header-left,
  .layout-main .layout-header .header-right { gap: 8px; }
}

.history-controls { display: flex; flex-shrink: 0; }
.history-controls .el-button { padding-inline: 7px; margin-left: 0; }
.layout-header .header-left { min-width: 0; }
.navigation-breadcrumb { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; line-height: 1.35; margin: 0; padding: 0; list-style: none; }
.navigation-breadcrumb li { display: flex; align-items: center; gap: 8px; }
.navigation-breadcrumb li span { color: var(--el-text-color-secondary); }
.navigation-breadcrumb a { color: var(--el-text-color-primary); text-decoration: none; }
.navigation-breadcrumb a[aria-current="page"] { font-weight: 700; }
.navigation-breadcrumb a:hover, .navigation-breadcrumb a:focus-visible { color: var(--el-color-primary); text-decoration: underline; }
@media (max-width: 720px) {
  .layout-header { --el-header-height: 72px; }
  .history-controls .el-button { padding-inline: 3px; }
  .navigation-breadcrumb { font-size: 12px; gap: 3px 5px; }
}
</style>
