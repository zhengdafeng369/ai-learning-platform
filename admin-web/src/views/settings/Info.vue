<script setup lang="ts">
import { computed, onActivated, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { institutionProfile, updateInstitutionProfile, type InstitutionDetails, type InstitutionProfile } from '@/api/tenant'
import { usePermissionStore } from '@/stores/permission'

const permission = usePermissionStore()
const readOnly = computed(() => permission.effective.readOnlyPages.includes('/settings/info'))
const profile = ref<InstitutionProfile>()
const loading = ref(false)
const editing = ref(false)
const saving = ref(false)
const draft = reactive<InstitutionDetails>({ tenantName: '', contactName: '', contactPhone: '', contactEmail: '', address: '' })

async function load() {
  if (loading.value || editing.value) return
  loading.value = true
  try { profile.value = (await institutionProfile()).data }
  catch { /* 请求层显示错误 */ }
  finally { loading.value = false }
}

function edit() {
  if (!profile.value || readOnly.value) return
  const fields = profile.value.details
  Object.assign(draft, {
    tenantName: fields.tenantName || '', contactName: fields.contactName || '',
    contactPhone: fields.contactPhone || '', contactEmail: fields.contactEmail || '',
    address: fields.address || ''
  })
  editing.value = true
}

async function save() {
  if (saving.value || readOnly.value || !editing.value) return
  if (!draft.tenantName.trim()) { ElMessage.warning('请输入机构名称'); return }
  saving.value = true
  try {
    profile.value = (await updateInstitutionProfile({ ...draft, tenantName: draft.tenantName.trim() })).data
    editing.value = false
    ElMessage.success('机构资料已保存')
  } catch { /* 请求层显示错误 */ }
  finally { saving.value = false }
}

onActivated(load)
</script>

<template>
  <el-card v-loading="loading" class="institution-profile">
    <template #header>
      <div class="profile-header">
        <strong>机构基本信息</strong>
        <el-button v-if="profile && !editing && !readOnly" type="primary" @click="edit">编辑资料</el-button>
      </div>
    </template>
    <template v-if="profile">
      <dl v-if="!editing" class="profile-fields">
        <div><dt>机构名称</dt><dd>{{ profile.details.tenantName }}</dd></div>
        <div><dt>机构编码</dt><dd>{{ profile.tenantCode }}</dd></div>
        <div><dt>机构状态</dt><dd><el-tag type="success">正常</el-tag></dd></div>
        <div><dt>联系人</dt><dd>{{ profile.details.contactName || '—' }}</dd></div>
        <div><dt>联系电话</dt><dd>{{ profile.details.contactPhone || '—' }}</dd></div>
        <div><dt>联系邮箱</dt><dd>{{ profile.details.contactEmail || '—' }}</dd></div>
        <div><dt>机构地址</dt><dd>{{ profile.details.address || '—' }}</dd></div>
      </dl>
      <el-form v-else label-position="top" :disabled="saving || readOnly" @submit.prevent="save">
        <el-form-item label="机构名称" required><el-input v-model="draft.tenantName" maxlength="100" /></el-form-item>
        <el-form-item label="联系人"><el-input v-model="draft.contactName" maxlength="50" /></el-form-item>
        <el-form-item label="联系电话"><el-input v-model="draft.contactPhone" type="tel" maxlength="30" /></el-form-item>
        <el-form-item label="联系邮箱"><el-input v-model.trim="draft.contactEmail" type="email" maxlength="100" /></el-form-item>
        <el-form-item label="机构地址"><el-input v-model="draft.address" type="textarea" maxlength="255" /></el-form-item>
        <el-button @click="editing = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="saving">保存资料</el-button>
      </el-form>
      <section v-if="profile.capacity" class="capacity">
        <h3>机构容量</h3>
        <dl class="profile-fields">
          <div><dt>学生名额</dt><dd>{{ profile.capacity.students }} / {{ profile.capacity.studentLimit ?? '不限' }}</dd></div>
          <div><dt>教师名额</dt><dd>{{ profile.capacity.teachers }} / {{ profile.capacity.teacherLimit ?? '不限' }}</dd></div>
          <div><dt>本月 AI 请求</dt><dd>{{ profile.capacity.calls }} / {{ profile.capacity.apiCallLimit ?? '不限' }}</dd></div>
          <div><dt>原图存储</dt><dd>{{ profile.capacity.storageMb }} / {{ profile.capacity.storageLimit ?? '不限' }} MB</dd></div>
        </dl>
      </section>
    </template>
    <el-result v-else-if="!loading" icon="warning" title="机构资料加载失败">
      <template #extra><el-button @click="load">重新加载</el-button></template>
    </el-result>
  </el-card>
</template>

<style scoped>
.capacity { margin-top: 20px; }
.institution-profile { max-width: 820px; }
.profile-header { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.profile-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr)); gap: 18px; margin: 0; }
.profile-fields div { min-width: 0; padding: 12px; background: var(--el-fill-color-light); border-radius: 6px; }
.profile-fields dt { color: var(--el-text-color-secondary); font-size: 13px; }
.profile-fields dd { margin: 8px 0 0; overflow-wrap: anywhere; }
</style>
