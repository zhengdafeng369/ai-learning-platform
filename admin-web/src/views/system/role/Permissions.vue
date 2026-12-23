<script setup lang="ts">
import { onActivated, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { configurablePermissionRole, getStudentAccess, rolePermissions, setStudentAccess, updatePermission, type FeatureItem, type PermissionRole } from '@/api/permissions'

const route = useRoute()
const role = ref<PermissionRole>(configurablePermissionRole(route.query.role) ?? 'ADMIN')
let requestId = 0
const rows = ref<FeatureItem[]>([])
const loading = ref(false)
const saving = ref('')
const roles = [
  { code: 'ADMIN', label: '机构管理员' },
  { code: 'TEACHER', label: '教师' },
  { code: 'STUDENT', label: '学生' }
]

async function load() {
  const selected = role.value
  const id = ++requestId
  loading.value = true
  rows.value = []
  try {
    const { data } = await rolePermissions(selected)
    if (id === requestId) rows.value = data
  } catch { /* 请求层显示错误 */ }
  finally { if (id === requestId) loading.value = false }
}
async function save(row: FeatureItem, read: boolean, write: boolean) {
  if (saving.value) return
  saving.value = row.feature
  try {
    await updatePermission(role.value, { ...row, rule: { read, write } })
    Object.assign(row.rule, { read, write })
    ElMessage.success('权限已保存')
  } catch { /* 请求层显示错误 */ }
  finally { saving.value = '' }
}
// 学生端总开关（A）：默认关闭，关闭时学生无法登录/使用学生端，学生自助注册暂停
const studentAccessEnabled = ref<boolean>()
const studentBusy = ref(false)
async function loadStudentAccess() {
  studentBusy.value = true
  try {
    studentAccessEnabled.value = (await getStudentAccess()).data
  } catch {
    studentAccessEnabled.value = undefined
  } finally { studentBusy.value = false }
}
async function changeStudentAccess(enabled: boolean) {
  studentBusy.value = true
  try {
    studentAccessEnabled.value = (await setStudentAccess(enabled)).data
    ElMessage.success(enabled ? '学生端总开关已开启' : '学生端总开关已关闭')
  } catch { /* 保留上次读取的状态 */ }
  finally { studentBusy.value = false }
}
watch(role, load)
watch(() => route.query.role, code => {
  const selected = configurablePermissionRole(code)
  if (route.path === '/permissions' && selected) role.value = selected
})
onActivated(() => { void load(); void loadStudentAccess() })
</script>

<template>
  <el-card v-loading="studentBusy">
    <template #header><strong>学生端开放管理</strong></template>
    <el-space wrap>
      <el-switch aria-label="开启学生端总开关" :model-value="studentAccessEnabled === true"
        :disabled="studentBusy || studentAccessEnabled === undefined" :loading="studentBusy"
        @change="changeStudentAccess" />
      <span>{{ studentAccessEnabled === undefined ? '未读取到学生端总开关' : studentAccessEnabled ? '学生端总开关已开启' : '学生端总开关已关闭' }}</span>
      <span>默认关闭。开启后可在机构列表开启「学生端控制」（B）批量打开该机构所有学生的「学生端登录」（C），也可在学生列表单独开启某个学生的 C；关闭后所有学生立即无法使用学生端，并会把已开启的机构开关（B）与学生开关（C）全部关闭。教师与管理员不受影响。</span>
    </el-space>
  </el-card>
  <el-card v-loading="loading">
    <template #header><strong>功能权限</strong></template>
    <el-radio-group v-model="role" :disabled="!!saving">
      <el-radio-button v-for="item in roles" :key="item.code" :value="item.code">{{ item.label }}</el-radio-button>
    </el-radio-group>
    <p>设置适用于所有机构内对应身份。关闭查看后，相关入口隐藏，后端也会拒绝读取和操作。角色仍受其机构和数据范围约束。</p>
    <el-table :data="rows" row-key="feature">
      <el-table-column label="功能" min-width="320">
        <template #default="{ row }">
          <div>{{ row.label }}</div>
          <small v-if="row.feature === 'SIMILAR_EXERCISE'">关闭查看会隐藏并禁止此功能。开启查看、关闭操作时，仅有有效权益的学生可以使用。</small>
        </template>
      </el-table-column>
      <el-table-column label="查看" min-width="110">
        <template #default="{ row }">
          <el-switch :model-value="row.rule.read" :disabled="!!saving"
            :aria-label="`${row.label}查看权限`" @change="(value: boolean | string | number) => save(row, !!value, !!value && row.rule.write)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="110">
        <template #default="{ row }">
          <el-switch :model-value="row.rule.write" :disabled="!row.rule.read || !!saving"
            :aria-label="`${row.label}操作权限`" @change="(value: boolean | string | number) => save(row, row.rule.read, !!value)" />
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>
