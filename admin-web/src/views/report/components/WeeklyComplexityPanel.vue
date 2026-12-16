<script setup lang="ts">
import { computed } from 'vue'
import type { WeeklyStudy } from '@/api/exam'
import { complexityLabels, complexityOutcomes, difficultyLabels, percent } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy }>()

const complexityRows = computed(() => (props.report.complexityResults ?? []).map(row => ({
  ...row,
  wrong: row.graded - row.correct,
  assessed: row.graded + row.blank,
  total: row.graded + row.blank + row.review,
})))
const difficultyRows = computed(() => (props.report.difficultyResults ?? []).map(row => ({
  ...row,
  wrong: row.graded - row.correct,
  assessed: row.graded + row.blank,
  total: row.graded + row.blank + row.review,
})))
// 没有题目的难度档位不占行，避免出现整行 0 的干扰项
const visibleDifficultyRows = computed(() => difficultyRows.value.filter(row => row.total > 0))
const complexityFocus = computed(() => {
  const basic = complexityRows.value.find(row => row.level === 1)
  const intermediate = complexityRows.value.find(row => row.level === 2)
  const advanced = complexityRows.value.find(row => row.level === 3)
  const minAssessed = 5
  const stableRate = 0.8

  if (!basic || basic.assessed < minAssessed) {
    return { label: '样本不足', advice: '先补做几道基础新题，再判断当前适合从哪一档开始练习。' }
  }
  if (basic.correct / basic.assessed < stableRate) {
    return { label: '基础巩固', advice: '回看基础题具体错在哪一步，针对反复出错的公式、读题条件或运算步骤做短练，再用新题验证。' }
  }
  if (!intermediate || intermediate.assessed < minAssessed) {
    return { label: '样本不足', advice: '本期基础题表现达到参考线。补做中档变形题，观察条件改变后能否选对方法。' }
  }
  if (intermediate.correct / intermediate.assessed < stableRate) {
    return { label: '变式进阶', advice: '从一道会做的基础题出发，每次改变一个条件，练习辨认题目结构、选择方法和衔接步骤。' }
  }
  if (!advanced || advanced.assessed < minAssessed) {
    return { label: '综合拓展', advice: '基础题和中档题均达到参考线。可以尝试综合题，积累拆题、建模和检验结论的证据。' }
  }
  return { label: '综合拓展', advice: advanced.correct / advanced.assessed < stableRate
    ? '按关键小问拆解尝试过的难题，找出卡在建模、策略选择还是结论检验，再练对应步骤。'
    : '三档均达到参考线。可以尝试陌生情境或多解题，练习比较解法并检验结论。' }
})
</script>

<template>
  <section class="panel">
    <div class="section-head"><h3>本期题目复杂度</h3></div>
    <p v-if="!report.current.graded && !report.current.blank && !report.current.review" class="muted">所选周期暂无作答数据。可以切换月份或季度查看更多记录。</p>
    <p v-else-if="!complexityRows.length" class="muted">当前报告未返回题目复杂度数据。</p>
    <template v-else>
      <figure class="accuracy-figure">
        <figcaption>各档题目正确率</figcaption>
        <div class="accuracy-chart">
          <div class="accuracy-axis" aria-hidden="true"><span>100%</span><span>50%</span><span>0%</span></div>
          <ul class="accuracy-columns">
            <li v-for="row in complexityRows.filter(item => item.level >= 1 && item.level <= 3)" :key="row.level">
              <strong>{{ row.assessed ? percent(row.correct, row.assessed) : '暂无样本' }}</strong>
              <div class="accuracy-plot" aria-hidden="true">
                <span v-if="row.assessed" class="accuracy-column" :class="{ 'zero-rate': row.correct === 0 }"
                  :style="{ height: `${100 * row.correct / row.assessed}%` }" />
              </div>
              <span>{{ complexityLabels[row.level].split(' · ')[0] }}</span>
              <small v-if="row.assessed" class="muted">答对 {{ row.correct }}/{{ row.assessed }} 题</small>
            </li>
          </ul>
        </div>
      </figure>
      <p class="muted">每条横幅展示该档题目的作答分布。正确率中未作答计错，未判定单列。</p>
      <ul class="complexity-chart">
        <li v-for="row in complexityRows.filter(item => item.level !== 0 || item.total > 0)" :key="row.level">
          <div class="complexity-heading">
            <strong>{{ complexityLabels[row.level] }}</strong>
            <span>正确率 {{ percent(row.correct, row.assessed) }} · 共 {{ row.total }} 题</span>
          </div>
          <div class="complexity-track" aria-hidden="true">
            <span v-for="outcome in complexityOutcomes" :key="outcome.key" :data-outcome="outcome.key"
              :style="{ width: row.total ? `${100 * row[outcome.key] / row.total}%` : '0%' }" />
          </div>
          <div class="complexity-counts">
            <span v-for="outcome in complexityOutcomes" :key="outcome.key">
              <i :data-outcome="outcome.key" aria-hidden="true"></i>{{ outcome.label }} {{ row[outcome.key] }}
            </span>
          </div>
        </li>
      </ul>
      <div class="complexity-advice">
        <strong>本期学习重点 · {{ complexityFocus.label }}</strong>
        <p>{{ complexityFocus.advice }}</p>
        <small class="muted">按所选范围的本期表现生成。每档至少 5 道可统计题，80% 为阶段参考线。</small>
      </div>
    </template>
  </section>
  <section class="panel">
    <div class="section-head"><h3>按难度统计对错</h3></div>
    <p v-if="!report.current.graded && !report.current.blank && !report.current.review" class="muted">所选周期暂无作答数据。可以切换月份或季度查看更多记录。</p>
    <p v-else-if="!visibleDifficultyRows.length" class="muted">当前报告未返回题目难度数据。</p>
    <template v-else>
      <el-table :data="visibleDifficultyRows" row-key="level" size="small">
        <el-table-column label="难度" min-width="100">
          <template #default="{ row }">{{ difficultyLabels[row.level] }}</template>
        </el-table-column>
        <el-table-column prop="total" label="题数" width="80" align="center" />
        <el-table-column prop="correct" label="正确" width="80" align="center" />
        <el-table-column prop="wrong" label="错误" width="80" align="center" />
        <el-table-column prop="blank" label="未作答" width="90" align="center" />
        <el-table-column prop="review" label="未判定" width="90" align="center" />
        <el-table-column label="正确率" width="90" align="center">
          <template #default="{ row }">{{ percent(row.correct, row.assessed) }}</template>
        </el-table-column>
      </el-table>
      <p class="muted">正确率按已判定作答与确认未作答合计计算（未作答计错），未判定单列。</p>
    </template>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
