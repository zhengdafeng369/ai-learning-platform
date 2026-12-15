<template>
  <el-card shadow="never">
    <template #header>
      <div class="card-header">
        <span>成员会员概览</span>
        <span class="help-text">只读，用于排课与催缴；不改变任何访问权限</span>
      </div>
    </template>

    <el-space wrap>
      <el-select v-if="platformAdmin" v-model="tenantId" filterable placeholder="选择机构" style="width: 240px" @change="load">
        <el-option v-for="row in organizations" :key="row.id" :label="row.name" :value="row.id" />
      </el-select>
      <el-input v-model="query" placeholder="按姓名筛选" clearable style="width: 200px" @keyup.enter="load" />
      <el-button type="primary" :loading="loading" :disabled="platformAdmin && !tenantId" @click="load">查询</el-button>
    </el-space>

    <p v-if="platformAdmin && !tenantId" class="help-text">请先选择要查看的机构。</p>

    <template v-if="overview">
      <el-descriptions :column="3" border size="small" class="org">
        <el-descriptions-item label="机构">{{ overview.organization.name }}</el-descriptions-item>
        <el-descriptions-item label="订阅到期">{{ overview.organization.subscriptionUntil || '无需订阅' }}</el-descriptions-item>
        <el-descriptions-item label="成员数">{{ overview.members.length }}</el-descriptions-item>
      </el-descriptions>

      <el-table :data="overview.members" empty-text="暂无成员" size="small">
        <el-table-column prop="name" label="姓名" min-width="120" />
        <el-table-column label="角色" width="90">
          <template #default="{ row }">{{ roleLabel(row.role) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="stateType(row.state)" size="small">{{ stateLabel(row.state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="可用" width="90">
          <template #default="{ row }">
            <el-tag :type="row.usable ? 'success' : 'danger'" size="small">{{ row.usable ? '可用' : '不可用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="source" label="来源" width="110" />
        <el-table-column label="到期日" width="120">
          <template #default="{ row }">{{ row.validUntil || '—' }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="判定说明" min-width="180" />
      </el-table>
    </template>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { billingMembers, billingTargets, type BillingTarget, type MemberOverview } from '@/api/billing'
import { useUserStore } from '@/stores/modules/user'

const user = useUserStore()
const platformAdmin = computed(() => user.userInfo?.role === 'SUPER_ADMIN')
const organizations = ref<BillingTarget[]>([])
const tenantId = ref('')
const query = ref('')
const overview = ref<MemberOverview | null>(null)
const loading = ref(false)

const STATE_LABELS: Record<string, string> = { paid: '已缴费/已开通', trial: '试用中', free: '无需付费', expired: '已过期' }

function stateLabel(state: string) {
  return STATE_LABELS[state] ?? state
}

function stateType(state: string): 'success' | 'warning' | 'danger' | 'info' {
  if (state === 'paid') return 'success'
  if (state === 'trial') return 'warning'
  if (state === 'expired') return 'danger'
  return 'info'
}

function roleLabel(role: string) {
  if (role === 'STUDENT') return '学生'
  if (role === 'TEACHER') return '教师'
  return role
}

async function load() {
  if (platformAdmin.value && !tenantId.value) return
  loading.value = true
  try {
    overview.value = (await billingMembers(tenantId.value || undefined, query.value.trim() || undefined)).data
  } catch {
    ElMessage.error('加载成员会员概览失败')
  } finally {
    loading.value = false
  }
}

async function loadOrganizations() {
  if (!platformAdmin.value) return
  try {
    organizations.value = (await billingTargets('INSTITUTION', '')).data
  } catch { /* 请求层显示错误 */ }
}

onMounted(() => {
  void loadOrganizations()
  void load()
})
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: baseline;
  gap: 12px;
}
.org {
  margin: 16px 0;
}
</style>
