<template>
  <div class="result-container">
    <el-card v-if="result">
      <h2>{{ result.practiceTitle }} - 批改结果</h2>
      <el-table :data="result.details">
        <el-table-column prop="questionNo" label="题号" />
        <el-table-column prop="studentAnswer" label="学生答案" />
        <el-table-column prop="correctAnswer" label="正确答案" />
        <el-table-column label="判定">
          <template #default="{row}">{{ row.isCorrect === true ? '正确' : row.isCorrect === false ? '错误' : '暂无法判定' }}</template>
        </el-table-column>
        <el-table-column prop="mistakeReason" label="错因" />
      </el-table>
      <!-- 知识点掌握情况雷达图（使用echarts） -->
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { getPracticeResult } from '@/api/practice'
const props = defineProps(['id'])
const result = ref(null)
onMounted(async () => {
  const res = await getPracticeResult(props.id)
  result.value = res.data
})
</script>