<script setup lang="ts">
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { subjectLabel, tiers } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy; showAll: boolean }>()
const emit = defineEmits<{
  (event: 'update:showAll', value: boolean): void
  (event: 'open-evidence', title: string, entries: StudyEvidence[]): void
}>()

function tierPoints(tier: string) {
  const rows = props.report.points.filter(point => point.tier === tier) || []
  return props.showAll ? rows : rows.slice(0, 5)
}
</script>

<template>
  <section class="panel">
    <div class="section-head"><h3>知识点分层</h3>
      <el-button v-if="tiers.some(tier => report.points.filter(p => p.tier === tier).length > 5)"
                 link type="primary" @click="emit('update:showAll', !showAll)">{{ showAll ? '收起' : '查看全部' }}</el-button>
    </div>
    <p class="muted">此前取最近 8 道评估题为参照；本期未考到或只有一道题时继续显示此前状态。分层参考已评估题目的难度。</p>
    <div v-for="tier in tiers" :key="tier" class="tier">
      <h4>{{ tier }}</h4>
      <el-table v-if="tierPoints(tier).length" :data="tierPoints(tier)" row-key="id" size="small">
        <el-table-column label="知识点" min-width="160">
          <template #default="{ row }">{{ row.name }} <small class="muted">{{ subjectLabel(row.subject) }}</small></template>
        </el-table-column>
        <el-table-column label="此前 → 当前" min-width="180">
          <template #default="{ row }">{{ row.previousStatus }} → {{ row.currentStatus }}</template>
        </el-table-column>
        <el-table-column label="本期答对" width="100">
          <template #default="{ row }">{{ row.currentCount ? row.currentCorrect + '/' + row.currentCount : '—' }}</template>
        </el-table-column>
        <el-table-column prop="change" label="变化" width="140" />
        <el-table-column label="题目依据" width="105">
          <template #default="{ row }">
            <el-button v-if="row.evidence.length" link type="primary" @click="emit('open-evidence', row.name, row.evidence)">查看错题</el-button>
          </template>
        </el-table-column>
      </el-table>
      <p v-else class="muted">暂无评估记录</p>
    </div>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
