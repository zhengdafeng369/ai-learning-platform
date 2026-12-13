<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { studentPage } from '@/api/student'
import * as echarts from 'echarts'

const router = useRouter()

const stats = ref({ total: 0, active: 0, mistakeCount: 0 })
const recentStudents = ref<any[]>([])
const gradeChartRef = ref<HTMLElement | null>(null)

const fetchData = async () => {
  try {
    const res = await studentPage({ pageNum: 1, pageSize: 5 })
    recentStudents.value = res.data?.records || []
    stats.value.total = Number(res.data?.total) || 0
    stats.value.active = recentStudents.value.filter((s: any) => s.status === 1).length
  } catch (e) { console.error('获取数据失败', e) }
}

const initGradeChart = () => {
  if (!gradeChartRef.value) return
  const chart = echarts.init(gradeChartRef.value)
  chart.setOption({
    tooltip: { trigger: 'item' },
    series: [{
      type: 'pie', radius: ['50%', '75%'], center: ['50%', '55%'],
      data: [
        { value: 15, name: '初一' }, { value: 20, name: '初二' }, { value: 25, name: '初三' },
        { value: 10, name: '高一' }, { value: 8, name: '高二' }, { value: 12, name: '高三' }
      ],
      emphasis: { itemStyle: { shadowBlur: 10, shadowOffsetX: 0, shadowColor: 'rgba(0,0,0,0.5)' } }
    }]
  })
}

onMounted(() => { fetchData(); setTimeout(initGradeChart, 200) })
</script>

<template>
  <div class="student-home">
    <h2>学生管理</h2>

    <!-- 统计卡片 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card" @click="router.push('/student/list')">
          <div class="stat-value">{{ stats.total }}</div>
          <div class="stat-label">学生总数</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card" @click="router.push('/student/list')">
          <div class="stat-value">{{ stats.active }}</div>
          <div class="stat-label">在读学生</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card" @click="router.push('/mistake')">
          <div class="stat-value">{{ stats.mistakeCount }}</div>
          <div class="stat-label">错题总数</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card" @click="router.push('/student/class')">
          <div class="stat-value">班级</div>
          <div class="stat-label">班级管理</div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 图表 + 最近学生 -->
    <el-row :gutter="16" style="margin-top:16px">
      <el-col :span="12">
        <el-card>
          <template #header><span class="card-title">年级分布</span></template>
          <div ref="gradeChartRef" style="height:280px" />
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card>
          <template #header><span class="card-title">最近加入的学生</span></template>
          <el-table :data="recentStudents" border stripe>
            <el-table-column prop="userName" label="姓名" />
            <el-table-column label="性别" width="60"><template #default="{row}">{{ row.gender === 1 ? '男' : row.gender === 2 ? '女' : '未知' }}</template></el-table-column>
            <el-table-column prop="grade" label="年级" width="70" />
            <el-table-column prop="className" label="班级" min-width="100" />
            <el-table-column label="操作" width="80">
              <template #default="{row}">
                <el-button type="primary" size="small" link @click="router.push('/student/list')">查看</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped lang="scss">
.student-home {
  padding: 20px;
  max-width: 1300px;

  h2 { margin: 0 0 16px 0; }

  .stat-row {
    .stat-card {
      cursor: pointer;
      text-align: center;
      transition: all 0.3s;

      &:hover { transform: translateY(-2px); }

      .stat-value {
        font-size: 28px;
        font-weight: bold;
        color: #409eff;
      }
      .stat-label {
        color: #999;
        font-size: 13px;
        margin-top: 4px;
      }
    }
  }

  .card-title { font-size: 16px; font-weight: 600; }
}
</style>