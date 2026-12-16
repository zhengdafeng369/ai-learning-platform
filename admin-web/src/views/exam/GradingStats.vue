<script setup lang="ts">
interface Tally { total: number; correct: number; wrong: number; blank: number; ungraded: number; rate: number | null }

defineProps<{
  gradeStats: Tally
  readStats: { total: number; answered: number; blank: number }
  difficultyStats: (Tally & { label: string })[]
}>()
</script>

<template>
  <el-row :gutter="24">
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value">{{ gradeStats.total }}</div>
        <div class="stat-label">题目总数</div>
      </div>
    </el-col>
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value is-correct">{{ gradeStats.correct }}</div>
        <div class="stat-label">正确</div>
      </div>
    </el-col>
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value is-wrong">{{ gradeStats.wrong }}</div>
        <div class="stat-label">错误</div>
      </div>
    </el-col>
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value is-blank">{{ gradeStats.blank }}</div>
        <div class="stat-label">未作答</div>
      </div>
    </el-col>
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value is-ungraded">{{ gradeStats.ungraded }}</div>
        <div class="stat-label">待复核</div>
      </div>
    </el-col>
    <el-col :xs="12" :sm="8" :md="4">
      <div class="stat-item">
        <div class="stat-value">{{ gradeStats.rate === null ? '—' : `${gradeStats.rate}%` }}</div>
        <div class="stat-label">正确率</div>
      </div>
    </el-col>
  </el-row>
  <p class="stat-note">
    共 {{ gradeStats.total }} 题 · 已读到作答 {{ readStats.answered }} · 未读到作答 {{ readStats.blank }} ·
    正确率 = 正确 ÷（正确 + 错误）
  </p>

  <h3>按难度统计对错</h3>
  <el-table v-if="difficultyStats.length" :data="difficultyStats" size="small" border class="difficulty-stats">
    <el-table-column prop="label" label="难度" min-width="90" />
    <el-table-column prop="total" label="题数" width="80" align="center" />
    <el-table-column prop="correct" label="正确" width="80" align="center" />
    <el-table-column prop="wrong" label="错误" width="80" align="center" />
    <el-table-column prop="blank" label="未作答" width="90" align="center" />
    <el-table-column prop="ungraded" label="待复核" width="90" align="center" />
    <el-table-column label="正确率" width="90" align="center">
      <template #default="{ row }">{{ row.rate === null ? '—' : `${row.rate}%` }}</template>
    </el-table-column>
  </el-table>
  <el-empty v-else description="暂无难度数据" :image-size="60" />
</template>

<style scoped>
.stat-item { text-align: center; padding: 20px 0; }
.stat-value { font-size: 32px; font-weight: bold; color: #409eff; }
.stat-value.is-correct { color: #33765e; }
.stat-value.is-wrong { color: #c95f53; }
.stat-value.is-blank { color: #bf8a32; }
.stat-value.is-ungraded { color: #7b8590; }
.stat-label { color: #999; font-size: 14px; margin-top: 4px; }
.stat-note { margin: 4px 0 0; color: var(--el-text-color-secondary); font-size: 13px; }
.difficulty-stats { margin-bottom: 24px; }
</style>
