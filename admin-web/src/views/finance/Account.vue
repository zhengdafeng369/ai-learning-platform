<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

interface StudentAccount {
  id: number
  studentName: string
  phone: string
  totalAmount: number
  usedAmount: number
  remainAmount: number
  remainHours: number
  status: number
  expireTime: string
}

const loading = ref(false)
const accountList = ref<StudentAccount[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const searchForm = reactive({ studentName: '', phone: '', status: null as number | null })

// ============ 充值弹窗 ============
const rechargeVisible = ref(false)
const rechargeForm = reactive({
  studentId: null as number | null,
  studentName: '',
  amount: 0,
  hours: 0,
  remark: ''
})
const recharging = ref(false)

const fetchList = async () => {
  loading.value = true
  try {
    // TODO: 替换真实接口
    accountList.value = [
      { id: 1, studentName: '张三', phone: '13800138001', totalAmount: 5000, usedAmount: 3200, remainAmount: 1800, remainHours: 18, status: 1, expireTime: '2026-12-31' },
      { id: 2, studentName: '李四', phone: '13800138002', totalAmount: 3000, usedAmount: 3000, remainAmount: 0, remainHours: 0, status: 2, expireTime: '2026-08-01' },
      { id: 3, studentName: '王五', phone: '13800138003', totalAmount: 8000, usedAmount: 1500, remainAmount: 6500, remainHours: 65, status: 1, expireTime: '2027-01-15' }
    ]
    total.value = 3
  } finally { loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { studentName: '', phone: '', status: null }); handleSearch() }

const handleRecharge = (row: StudentAccount) => {
  rechargeForm.studentId = row.id
  rechargeForm.studentName = row.studentName
  rechargeForm.amount = 0
  rechargeForm.hours = 0
  rechargeForm.remark = ''
  rechargeVisible.value = true
}

const submitRecharge = async () => {
  if (rechargeForm.amount <= 0 && rechargeForm.hours <= 0) {
    ElMessage.warning('请输入充值金额或课时')
    return
  }
  recharging.value = true
  try {
    // TODO: 调用真实接口
    ElMessage.success(`为「${rechargeForm.studentName}」充值成功`)
    rechargeVisible.value = false
    fetchList()
  } finally { recharging.value = false }
}

const getStatusTag = (s: number) => s === 1 ? { text: '正常', type: 'success' } : { text: '已用完', type: 'danger' }

onMounted(() => fetchList())
</script>

<template>
  <div class="account-container">
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="学生姓名"><el-input v-model="searchForm.studentName" placeholder="请输入" clearable style="width:150px" /></el-form-item>
        <el-form-item label="手机号"><el-input v-model="searchForm.phone" placeholder="请输入" clearable style="width:150px" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" placeholder="全部" clearable style="width:100px">
            <el-option label="正常" :value="1" /><el-option label="已用完" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card>
      <div class="table-header"><span class="table-title">学生账户列表</span></div>
      <el-table :data="accountList" v-loading="loading" border stripe>
        <el-table-column prop="studentName" label="学生姓名" min-width="100" />
        <el-table-column prop="phone" label="手机号" width="130" />
        <el-table-column label="充值总额" width="120"><template #default="{row}"><span style="color:#409eff;font-weight:bold">¥{{ row.totalAmount }}</span></template></el-table-column>
        <el-table-column label="已消费" width="120"><template #default="{row}">¥{{ row.usedAmount }}</template></el-table-column>
        <el-table-column label="余额" width="120"><template #default="{row}"><span :style="{color:row.remainAmount>0?'#67c23a':'#f56c6c',fontWeight:'bold'}">¥{{ row.remainAmount }}</span></template></el-table-column>
        <el-table-column prop="remainHours" label="剩余课时" width="100" />
        <el-table-column label="状态" width="80"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column prop="expireTime" label="有效期至" width="120" />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{row}"><el-button type="primary" size="small" link @click="handleRecharge(row)">充值</el-button></template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>

    <!-- 充值弹窗 -->
    <el-dialog v-model="rechargeVisible" title="充值" width="450px">
      <el-form label-width="100px">
        <el-form-item label="学生">{{ rechargeForm.studentName }}</el-form-item>
        <el-form-item label="充值金额"><el-input-number v-model="rechargeForm.amount" :min="0" :step="100" style="width:100%" /></el-form-item>
        <el-form-item label="充值课时"><el-input-number v-model="rechargeForm.hours" :min="0" :step="1" style="width:100%" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="rechargeForm.remark" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="rechargeVisible=false">取消</el-button><el-button type="primary" :loading="recharging" @click="submitRecharge">确认充值</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.account-container { padding:20px; max-width:1100px; .search-card{margin-bottom:16px} .table-header{margin-bottom:16px; .table-title{font-size:16px;font-weight:600}} }
</style>