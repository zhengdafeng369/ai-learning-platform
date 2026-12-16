<script setup lang="ts">
import { useClassOptions } from '../composables/useClassOptions'

defineProps<{ detailData: any }>()
const visible = defineModel<boolean>({ required: true })
const { getGradeLabel, getClassTypeLabel, getStatusTag } = useClassOptions()
</script>

<template>
  <!-- ===== 详情弹窗：只显示班级基本信息 ===== -->
  <el-dialog v-model="visible" title="班级详情" width="min(600px, 94vw)" destroy-on-close>
    <el-descriptions v-if="detailData" :column="2" border>
      <el-descriptions-item label="班级名称">{{ detailData.className }}</el-descriptions-item>
      <el-descriptions-item label="编码">{{ detailData.classCode || '-' }}</el-descriptions-item>
      <el-descriptions-item label="年级">{{ getGradeLabel(detailData.gradeCode) }}</el-descriptions-item>
      <el-descriptions-item label="类型">{{ getClassTypeLabel(detailData.classType) }}</el-descriptions-item>
      <el-descriptions-item label="人数">{{ detailData.currentStudentCount }}/{{ detailData.maxStudentCount }}</el-descriptions-item>
      <el-descriptions-item label="状态"><el-tag :type="getStatusTag(detailData.status).type" size="small">{{ getStatusTag(detailData.status).text }}</el-tag></el-descriptions-item>
      <el-descriptions-item label="教室">{{ detailData.classroom || '-' }}</el-descriptions-item>
      <el-descriptions-item label="班主任">{{ detailData.headTeacherName || '-' }}</el-descriptions-item>
      <el-descriptions-item label="带班费">¥{{ detailData.headTeacherClassFee || 0 }}/班</el-descriptions-item>
      <el-descriptions-item label="任课老师">{{ detailData.assistantTeacherName || '-' }}</el-descriptions-item>
      <el-descriptions-item label="课时费">¥{{ detailData.assistantTeacherHourlyRate || 0 }}/节</el-descriptions-item>
      <el-descriptions-item label="班级学生" :span="2">
        <el-space v-if="detailData.students?.length" wrap>
          <el-tag v-for="student in detailData.students" :key="student.id" type="info">{{ student.name }}</el-tag>
        </el-space>
        <span v-else>{{ detailData.studentNames || '暂无学生' }}</span>
      </el-descriptions-item>

      <el-descriptions-item label="有效期">{{ detailData.startDate || '-' }} ~ {{ detailData.endDate || '-' }}</el-descriptions-item>
      <el-descriptions-item label="介绍" :span="2">{{ detailData.description || '-' }}</el-descriptions-item>
      <el-descriptions-item label="创建时间">{{ detailData.createTime || '-' }}</el-descriptions-item>
    </el-descriptions>
    <template #footer>
      <el-button type="primary" @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>
