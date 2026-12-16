<script setup lang="ts">
import { registrationSourceLabel } from '@/utils/registrationSource'
import type { StudentInfo } from '@/api/student'
import { formatDate, getGenderLabel } from '../composables/studentDisplay'

defineProps<{ detailData: StudentInfo | null; canManage: boolean }>()
const visible = defineModel<boolean>({ required: true })
</script>

<template>
  <!-- 详情弹窗 -->
  <el-dialog v-model="visible" title="学生详情" width="min(520px, 94vw)" destroy-on-close>
    <el-descriptions v-if="detailData" :column="2" border>
      <el-descriptions-item label="姓名">{{ detailData.userName }}</el-descriptions-item>
      <el-descriptions-item label="性别">{{ getGenderLabel(detailData.gender) }}</el-descriptions-item>
      <el-descriptions-item v-if="canManage" label="身份证号">{{ detailData.idCard || '-' }}</el-descriptions-item>
      <el-descriptions-item v-if="canManage" label="出生日期">{{ detailData.birthday || '-' }}</el-descriptions-item>
      <el-descriptions-item label="手机号">{{ detailData.phone }}</el-descriptions-item>
      <el-descriptions-item label="注册来源">{{ registrationSourceLabel(detailData.registrationSource) }}</el-descriptions-item>
      <el-descriptions-item label="邮箱">{{ detailData.email || '-' }}</el-descriptions-item>
      <el-descriptions-item label="年级">{{ detailData.grade || '-' }}</el-descriptions-item>
      <el-descriptions-item v-if="canManage" label="地址">{{ detailData.address || '-' }}</el-descriptions-item>
      <el-descriptions-item label="加入时间">{{ formatDate(detailData.joinTime) }}</el-descriptions-item>
      <el-descriptions-item label="最后登录">{{ formatDate(detailData.lastLoginTime) }}</el-descriptions-item>
    </el-descriptions>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>
