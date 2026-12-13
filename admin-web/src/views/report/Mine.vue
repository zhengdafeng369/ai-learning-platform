<script setup lang="ts">
import { ref, onMounted } from 'vue'
import * as echarts from 'echarts'

const radarRef = ref<HTMLElement | null>(null)
const userName = ref('张三')
const summary = ref('你是逻辑型学习者，代数直觉优秀，几何空间想象力有待提升。近期进步明显，继续加油！')

const radarData = ref([
  { name: '代数思维', value: 85 }, { name: '几何直观', value: 45 }, { name: '运算能力', value: 72 },
  { name: '数据分析', value: 60 }, { name: '解题策略', value: 55 }, { name: '审题习惯', value: 78 }
])

const weakPoints = ref(['圆的切线性质', '一元二次方程应用'])
const strongPoints = ref(['二次函数', '因式分解'])
const recentExams = ref([
  { name: '6月月考', score: 82, date: '2026-06-10' },
  { name: '5月月考', score: 75, date: '2026-05-08' },
  { name: '期中考试', score: 70, date: '2026-04-15' }
])

const initRadar = () => {
  if (!radarRef.value) return
  const chart = echarts.init(radarRef.value)
  chart.setOption({
    radar: { indicator: radarData.value.map(d => ({ name: d.name, max: 100 })), center: ['50%','55%'], radius:'70%' },
    series: [{ type:'radar', data:[{ value:radarData.value.map(d=>d.value), name:'当前能力', areaStyle:{color:'rgba(64,158,255,0.2)'} }] }]
  })
}

onMounted(() => { setTimeout(initRadar, 100) })
</script>

<template>
  <div class="mine-profile">
    <el-card class="header-card">
      <h2>{{ userName }}，你好！</h2>
      <p class="summary-text">{{ summary }}</p>
    </el-card>

    <el-row :gutter="16" style="margin-top:16px">
      <el-col :span="12">
        <el-card><template #header><span class="card-title">能力雷达图</span></template><div ref="radarRef" style="height:350px" /></el-card>
      </el-col>
      <el-col :span="12">
        <el-card>
          <template #header><span class="card-title">知识掌握</span></template>
          <div class="section"><div class="section-title">优势领域</div><el-tag v-for="s in strongPoints" :key="s" type="success" style="margin:4px">{{ s }}</el-tag></div>
          <div class="section" style="margin-top:16px"><div class="section-title">需要加强</div><el-tag v-for="w in weakPoints" :key="w" type="danger" style="margin:4px">{{ w }}</el-tag></div>
        </el-card>
      </el-col>
    </el-row>

    <el-card style="margin-top:16px">
      <template #header><span class="card-title">最近考试</span></template>
      <el-table :data="recentExams" border stripe>
        <el-table-column prop="name" label="考试名称" />
        <el-table-column prop="date" label="日期" />
        <el-table-column label="分数"><template #default="{row}"><span :style="{color:row.score>=80?'#67c23a':row.score>=60?'#e6a23c':'#f56c6c',fontWeight:'bold'}">{{ row.score }}</span></template></el-table-column>
        <el-table-column label="趋势"><template #default="{ $index }"><span v-if="$index===0">-</span><span v-else :style="{color:recentExams[$index].score>recentExams[$index-1].score?'#67c23a':'#f56c6c'}">{{ recentExams[$index].score>recentExams[$index-1].score?'↑上升':'↓下降' }}</span></template></el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped lang="scss">
.mine-profile { padding:20px; max-width:1000px; .header-card{background:linear-gradient(135deg,#667eea,#764ba2);color:#fff;h2{margin:0}.summary-text{margin-top:12px;opacity:0.9}} .card-title{font-size:16px;font-weight:600} .section{.section-title{font-weight:600;margin-bottom:8px}} }
</style>