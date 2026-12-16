<template>
  <div class="user-container">
    <div class="role-tabs" role="group" aria-label="按角色分类">
      <el-button :type="selectedRole === null ? 'primary' : 'default'" :aria-pressed="selectedRole === null"
                 @click="selectRole(null)">全部角色</el-button>
      <el-button v-for="item in roleTabs" :key="item.code"
                 :type="selectedRole === item.code ? 'primary' : 'default'" :aria-pressed="selectedRole === item.code"
                 @click="selectRole(item.code)">{{ item.label }}</el-button>
    </div>
    <!-- 搜索栏 -->
    <el-form :inline="true" :model="searchForm" class="search-form">
      <el-form-item label="用户名">
        <el-input v-model="searchForm.userName" placeholder="请输入用户名" clearable />
      </el-form-item>
      <el-form-item label="手机号">
        <el-input v-model="searchForm.phone" placeholder="请输入手机号" clearable />
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="searchForm.status" placeholder="请选择状态" clearable style="width: 120px;">
          <el-option :value="1" label="正常" />
          <el-option :value="0" label="禁用" />
        </el-select>
      </el-form-item>
      <el-form-item label="用户类型">
        <el-select v-model="searchForm.userType" placeholder="请选择用户类型" clearable style="width: 120px;">
          <el-option value="INSTITUTION" label="机构账号" />
          <el-option value="INDEPENDENT" label="独立账号" />
          <el-option value="SAAS_ADMIN" label="平台账号" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="resetSearch">重置</el-button>
        <el-button type="success" @click="handleAdd">新增用户</el-button>
      </el-form-item>
    </el-form>

    <!-- 表格 -->
    <el-table :data="tableData" border stripe v-loading="loading">
      <el-table-column prop="userName" label="用户名" min-width="120" />
      <el-table-column prop="phone" label="手机号" width="130" />
      <el-table-column prop="email" label="邮箱" min-width="180" />
      <el-table-column label="状态" width="80" align="center">
        <template #default="{ row }">
          <el-tag :type="Number(row.status) === 1 ? 'success' : 'danger'">
            {{ Number(row.status) === 1 ? '正常' : '禁用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="userType" label="用户类型" min-width="112" :formatter="formatUserType" />
      <el-table-column prop="role" label="权限角色" min-width="125">
        <template #default="{ row }">
          <el-tag v-if="row.role" :type="row.role === 'SUPER_ADMIN' ? 'warning' : 'info'" effect="light">
            {{ roleLabels[row.role as string] || row.role }}
          </el-tag>
          <span v-else>未分配</span>
        </template>
      </el-table-column>
      <el-table-column prop="tenantName" label="所属机构" min-width="170" :formatter="formatInstitution" />
      <el-table-column v-if="hasStudent" label="年级" width="100">
        <template #default="{ row }"><span v-if="row.role === 'STUDENT'">{{ row.grade || '未设置' }}</span></template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="160" />
      <el-table-column label="操作" fixed="right" width="260" align="center">
        <template #default="{ row }">
          <el-button link type="primary" @click="handleEdit(row)">编辑</el-button>
          <el-button link type="warning" @click="handleResetPwd(row)">重置密码</el-button>
          <el-button link type="danger" @click="handleDelete(row.id)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <AppPagination
        v-model:current-page="pageParams.pageNum"
        v-model:page-size="pageParams.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        @size-change="fetchData"
        @current-change="fetchData"
    />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="700px" destroy-on-close>
      <el-form :model="formData" label-width="100px" ref="formRef" :rules="rules">
        <el-form-item v-if="!formData.id && formData.userType === 'INSTITUTION'" label="所属机构" required>
          <el-select v-model="formData.tenantId" filterable>
            <el-option v-for="org in institutions" :key="org.id" :label="org.tenantName" :value="org.id" />
          </el-select>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="用户名" prop="userName">
              <el-input v-model="formData.userName" placeholder="请输入用户名" />
            </el-form-item>
          </el-col>
          <el-col v-if="!formData.id" :span="12">
            <el-form-item label="密码" prop="password">
              <el-input v-model="formData.password" type="password" show-password placeholder="至少 12 个字符" autocomplete="new-password" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="手机号">
              <el-input v-model="formData.phone" placeholder="请输入手机号" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱">
              <el-input v-model="formData.email" placeholder="请输入邮箱" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="身份证号">
              <el-input v-model="formData.idCard" placeholder="请输入身份证号" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="地址">
              <el-input v-model="formData.address" placeholder="请输入地址" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="性别">
              <el-radio-group v-model="formData.gender">
                <el-radio :value="0">未知</el-radio>
                <el-radio :value="1">男</el-radio>
                <el-radio :value="2">女</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="状态" prop="status">
              <el-radio-group v-model="formData.status">
                <el-radio :value="1">正常</el-radio>
                <el-radio :value="0">禁用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="用户类型" prop="userType">
              <el-input v-if="formData.id" :model-value="formatUserType(formData)" readonly />
              <el-select v-else v-model="formData.userType" placeholder="请选择用户类型" clearable @change="onUserTypeChange">
                <el-option value="INSTITUTION" label="机构账号" />
                <el-option value="INDEPENDENT" label="独立账号" />
                <el-option value="SAAS_ADMIN" label="平台账号" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col v-if="formData.id" :span="12">
            <el-form-item label="权限角色">
              <el-input :model-value="formData.role ? roleLabels[formData.role] || formData.role : '未分配'" readonly />
            </el-form-item>
          </el-col>
          <el-col v-if="formData.id" :span="12">
            <el-form-item label="所属机构">
              <el-input :model-value="formatInstitution(formData)" readonly />
            </el-form-item>
          </el-col>
          <el-col v-if="formData.role === 'STUDENT'" :span="12">
            <el-form-item label="年级">
              <el-input :model-value="formData.grade || '未设置'" readonly />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="备注">
              <el-input v-model="formData.remark" type="textarea" rows="3" placeholder="请输入备注" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitForm" :loading="submitLoading">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { onMounted } from 'vue'
import { useUserList } from './composables/useUserList'
import { useUserForm } from './composables/useUserForm'

const {
  institutions, searchForm, tableData, total, loading, selectedRole, pageParams,
  roleLabels, roleTabs, formatInstitution, formatUserType, hasStudent,
  fetchData, fetchRoleList, handleSearch, selectRole, resetSearch
} = useUserList()
const {
  dialogVisible, dialogTitle, submitLoading, formRef, formData, rules,
  onUserTypeChange, handleAdd, handleEdit, handleDelete, handleResetPwd, submitForm
} = useUserForm(fetchData)

onMounted(() => {
  fetchData()
  fetchRoleList()
})
</script>

<style scoped lang="scss" src="./index.scss">.role-tabs { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 16px; }
.role-tabs :deep(.el-button + .el-button) { margin-left: 0; }
</style>
