<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { packagePage, packageAdd, packageUpdate, packageDelete, packageDetail, type PackageInfo } from '@/api/package'

const loading = ref(false)
const pkgList = ref<PackageInfo[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const searchForm = reactive({ packageName: '', status: null as number | null })

const dialogVisible = ref(false)
const dialogTitle = ref('新增容量规格')
const saving = ref(false)
const formData = reactive<PackageInfo>({
  packageName: '', packageCode: '', studentLimit: 10, teacherLimit: 2,
  apiCallLimit: 1000, storageLimit: 1024, priceMonth: 0, priceYear: 0,
  features: '', status: 1, sortOrder: 0
})

const fetchList = async () => {
  loading.value = true
  try {
    const res = await packagePage({
      pageNum: pageNum.value, pageSize: pageSize.value,
      packageName: searchForm.packageName || undefined,
      status: searchForm.status
    })
    pkgList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0
  } finally { loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { packageName: '', status: null }); handleSearch() }

const handleAdd = () => {
  dialogTitle.value = '新增容量规格'
  Object.assign(formData, {
    id: undefined, packageName: '', packageCode: '', studentLimit: 10, teacherLimit: 2,
    apiCallLimit: 1000, storageLimit: 1024, priceMonth: 0, priceYear: 0,
    features: '', status: 1, sortOrder: 0
  })
  dialogVisible.value = true
}

const handleEdit = async (row: PackageInfo) => {
  dialogTitle.value = '编辑容量规格'
  try {
    const res = await packageDetail(row.id!)
    Object.assign(formData, res.data)
  } catch (e) { console.error('获取详情失败', e) }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!formData.packageName) { ElMessage.warning('请输入规格名称'); return }
  saving.value = true
  try {
    if (formData.id) {
      await packageUpdate(formData.id, formData)
      ElMessage.success('修改成功')
    } else {
      await packageAdd(formData)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') } finally { saving.value = false }
}

const handleDelete = (row: PackageInfo) => {
  ElMessageBox.confirm(`确定删除「${row.packageName}」？`, '确认', { type: 'warning' })
      .then(async () => { await packageDelete(row.id!); ElMessage.success('删除成功'); fetchList() }).catch(() => {})
}

const handleToggleStatus = async (row: PackageInfo) => {
  const newStatus = Number(row.status) === 1 ? 0 : 1
  try {
    await packageUpdate(row.id!, { ...row, status: newStatus })
    ElMessage.success(newStatus === 1 ? '已上架' : '已下架')
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

const getStatusTag = (s: number | string) => Number(s) === 1 ? 'success' as const : 'danger' as const
const getStatusText = (s: number | string) => Number(s) === 1 ? '上架' : '下架'

onMounted(() => fetchList())
</script>

<template>
  <div class="package-container">
    <p class="help-text">容量规格用于机构审核开通时分配资源。月卡、季卡等订阅价格和个人功能额度在「收费标准」设置。</p>
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="规格名称"><el-input v-model="searchForm.packageName" placeholder="请输入" clearable style="width:180px" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" placeholder="全部" clearable style="width:100px">
            <el-option label="上架" :value="1" /><el-option label="下架" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card>
      <div class="table-header">
        <span class="table-title">容量规格（共 {{ total }} 个）</span>
        <el-button type="primary" @click="handleAdd">新增容量规格</el-button>
      </div>
      <details class="page-help">
        <summary>查看规格和操作说明</summary>
        <dl>
          <dt>筛选</dt><dd>按规格名称或上架状态查找。重置会清空筛选并返回第一页。</dd>
          <dt>规格名称与编码</dt><dd>名称供管理员识别和选择，编码用于系统标识规格。</dd>
          <dt>学生、教师上限</dt><dd>分别设置分配给机构的学生和教师名额。</dd>
          <dt>API 月调用与存储</dt><dd>限制机构每自然月的 AI 业务请求和保留的试卷、答题卡原图容量，存储单位为 MB。0 表示该项没有可用额度。</dd>
          <dt>新增与编辑</dt><dd>创建或修改可分配的规格。机构开通或切换规格时会保存该规格的容量。修改规格模板供后续分配使用。</dd>
          <dt>上架与下架</dt><dd>上架后可在机构注册审核时选择。下架后从可选规格中移除。</dd>
          <dt>删除</dt><dd>将规格从管理列表移除。需要保留供以后使用的规格可以先下架。</dd>
        </dl>
      </details>
      <el-table :data="pkgList" v-loading="loading" border stripe>
        <el-table-column type="index" label="序号" width="55" />
        <el-table-column prop="packageName" label="规格名称" min-width="120" />
        <el-table-column prop="packageCode" label="编码" width="100" />
        <el-table-column prop="studentLimit" label="学生上限" width="80" />
        <el-table-column prop="teacherLimit" label="教师上限" width="80" />
        <el-table-column prop="apiCallLimit" label="AI 月请求" width="95" />
        <el-table-column prop="storageLimit" label="原图存储 (MB)" width="120" />
        <el-table-column label="状态" width="80">
          <template #default="{row}"><el-tag :type="getStatusTag(row.status)" size="small">{{ getStatusText(row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{row}">
            <el-button type="primary" size="small" link @click="handleEdit(row)">编辑</el-button>
            <el-button :type="Number(row.status)===1?'warning':'success'" size="small" link @click="handleToggleStatus(row)">
              {{ Number(row.status) === 1 ? '下架' : '上架' }}
            </el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px" :close-on-click-modal="false">
      <el-form :model="formData" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="规格名称" required><el-input v-model="formData.packageName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="规格编码"><el-input v-model="formData.packageCode" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="学生上限"><el-input-number v-model="formData.studentLimit" :min="1" style="width:100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="教师上限"><el-input-number v-model="formData.teacherLimit" :min="1" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="API月调用"><el-input-number v-model="formData.apiCallLimit" :min="0" style="width:100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="存储(MB)"><el-input-number v-model="formData.storageLimit" :min="0" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="排序"><el-input-number v-model="formData.sortOrder" :min="0" style="width:200px" /></el-form-item>
        <el-form-item label="功能权限JSON"><el-input v-model="formData.features" type="textarea" :rows="3" /></el-form-item>
        <el-form-item label="状态"><el-switch v-model="formData.status" :active-value="1" :inactive-value="0" /></el-form-item>
        <p class="help-text">排序值越小越靠前。功能权限 JSON 用于记录规格的扩展配置，个人 AI 用量在「收费标准」设置。</p>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.package-container { padding:20px; max-width:1300px; .search-card{margin-bottom:16px} .table-header{display:flex;justify-content:space-between;align-items:center;margin-bottom:16px;.table-title{font-size:16px;font-weight:600}} }
  .help-text, .page-help { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
  .page-help { margin-bottom: 12px; }
  .page-help summary { cursor: pointer; color: var(--el-color-primary); }
  .page-help dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 12px; }
  .page-help dt { font-weight: 600; }
  .page-help dd { margin: 0; }
</style>