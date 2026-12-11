<template>
  <div class="role-container">
    <!-- 搜索栏 -->
    <el-form :inline="true" :model="searchForm" class="search-form">
      <el-form-item label="角色名称">
        <el-input v-model="searchForm.roleName" placeholder="请输入" clearable />
      </el-form-item>
      <el-form-item label="角色编码">
        <el-input v-model="searchForm.roleCode" placeholder="请输入" clearable />
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="searchForm.status" placeholder="请选择" clearable>
          <el-option :value="1" label="正常" />
          <el-option :value="0" label="禁用" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="resetSearch">重置</el-button>
        <el-button type="success" @click="handleAdd">新增角色</el-button>
      </el-form-item>
    </el-form>

    <!-- 表格 -->
    <el-table :data="tableData" border stripe>
      <el-table-column prop="roleName" label="角色名称" />
      <el-table-column prop="roleCode" label="角色编码" />
      <el-table-column label="目录状态">
        <template #default="{ row }">
          <el-tag :type="roleStatus(row.status) === 1 ? 'success' : roleStatus(row.status) === 0 ? 'danger' : 'info'">
            {{ roleStatus(row.status) === 1 ? '正常' : roleStatus(row.status) === 0 ? '禁用' : '未设置' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" />
      <el-table-column prop="createTime" label="创建时间" width="180" />
      <el-table-column label="操作" fixed="right" width="180">
        <template #default="{ row }">
          <el-button link type="primary" @click="handleEdit(row)">编辑</el-button>
          <el-button v-if="configurablePermissionRole(row.roleCode)" link type="primary"
                     @click="handleAssignPerm(row.roleCode)">分配权限</el-button>
          <el-button link type="danger" @click="handleDelete(row.id)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <AppPagination
        v-model:current-page="pageParams.pageNum"
        v-model:page-size="pageParams.pageSize"
        :total="total"
        :page-sizes="[10, 20, 30, 50, 100]"
        @size-change="fetchData"
        @current-change="fetchData"
    />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="500px">
      <el-form :model="formData" label-width="100px" ref="formRef" :rules="rules">
        <el-form-item label="角色名称" prop="roleName">
          <el-input v-model="formData.roleName" />
        </el-form-item>
        <el-form-item label="角色编码" prop="roleCode">
          <el-input v-model="formData.roleCode" :disabled="!!formData.id" />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="formData.status">
            <el-radio :value="1">正常</el-radio>
            <el-radio :value="0">禁用</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="formData.remark" type="textarea" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitForm">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { configurablePermissionRole } from '@/api/permissions'
import { ElMessage, ElMessageBox } from 'element-plus'
import { rolePage, roleAdd, roleUpdate, roleDelete, roleDetail } from '@/api/role'

const router = useRouter()

function roleStatus(value: unknown): 0 | 1 | undefined {
  if (value === 1 || value === '1') return 1
  if (value === 0 || value === '0') return 0
  return undefined
}

const searchForm = reactive({ roleName: '', roleCode: '', status: undefined })
const tableData = ref([])
const total = ref(0)
const pageParams = reactive({ pageNum: 1, pageSize: 10 })
const dialogVisible = ref(false)
const dialogTitle = ref('')
const formData = reactive({
  id: undefined,
  roleName: '',
  roleCode: '',
  status: 1 as number | undefined,
  remark: '',
})
const formRef = ref()

const rules = {
  roleName: [{ required: true, message: '请输入角色名称', trigger: 'blur' }],
  roleCode: [{ required: true, message: '请输入角色编码', trigger: 'blur' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }],
}

const fetchData = async () => {
  const res = await rolePage({ ...searchForm, ...pageParams })
  tableData.value = res.data.records
  total.value = res.data.total
}

const handleSearch = () => {
  pageParams.pageNum = 1
  fetchData()
}
const resetSearch = () => {
  searchForm.roleName = ''
  searchForm.roleCode = ''
  searchForm.status = undefined
  handleSearch()
}

const handleAdd = () => {
  dialogTitle.value = '新增角色'
  Object.assign(formData, { id: undefined, roleName: '', roleCode: '', status: 1, remark: '' })
  dialogVisible.value = true
}

const handleEdit = async (row: any) => {
  const res = await roleDetail(row.id)
  Object.assign(formData, res.data, { status: roleStatus(res.data.status) })
  dialogTitle.value = '编辑角色'
  dialogVisible.value = true
}

const handleDelete = (id: number) => {
  ElMessageBox.confirm('确认删除该角色吗？', '提示', { type: 'warning' })
      .then(async () => {
        await roleDelete(id)
        ElMessage.success('删除成功')
        fetchData()
      })
      .catch(() => {})
}

function handleAssignPerm(code: string) {
  const role = configurablePermissionRole(code)
  if (role) void router.push({ path: '/permissions', query: { role } })
}

const submitForm = async () => {
  await formRef.value?.validate()
  const api = formData.id ? roleUpdate : roleAdd
  await api(formData)
  ElMessage.success(formData.id ? '更新成功' : '新增成功')
  dialogVisible.value = false
  fetchData()
}

onMounted(() => fetchData())
</script>

<style scoped lang="scss">
.role-container {
  padding: 20px;
}
.search-form {
  margin-bottom: 20px;
}
</style>