<script setup lang="ts">
import { computed } from 'vue'
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { masteryCauses, masteryTagType, subjectLabel } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy }>()
const emit = defineEmits<{ (event: 'open-evidence', title: string, entries: StudyEvidence[]): void }>()

// 近 30 天出现过错误或未完成的知识点，后端已按状态和最近错误时间排序，此处不截断
const masteryPoints = computed(() => props.report.masteryPoints ?? [])
</script>

<template>
  <section class="panel">
    <div class="section-head">
      <h3>近期薄弱知识点</h3>
      <span class="muted">近 30 天出现答错、空白或未判定的知识点，全部列出</span>
    </div>
    <p v-if="!masteryPoints.length" class="muted">近 30 天没有需要关注的知识点。</p>
    <template v-else>
      <el-table :data="masteryPoints" row-key="id" size="small">
        <el-table-column label="知识点" min-width="150">
          <template #default="{ row }">
            {{ row.name }} <small class="muted">{{ subjectLabel(row.subject) }}</small>
          </template>
        </el-table-column>
        <el-table-column label="状态" min-width="120">
          <template #default="{ row }">
            <el-tag size="small" :type="masteryTagType(row.status)">{{ row.status }}</el-tag>
            <el-tag v-if="row.flag" size="small" type="warning" effect="plain">{{ row.flag }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="趋势" width="65" align="center">
          <template #default="{ row }"><span class="mastery-trend" :data-trend="row.trend">{{ row.trend }}</span></template>
        </el-table-column>
        <el-table-column label="加权正确率" width="100" align="center">
          <template #default="{ row }">{{ row.sampleCount ? row.rate + '%' : '—' }}</template>
        </el-table-column>
        <el-table-column label="近 10 次" width="90" align="center">
          <template #default="{ row }">{{ row.recentCount ? row.recentCorrect + '/' + row.recentCount : '—' }}</template>
        </el-table-column>
        <el-table-column label="最近错误" width="105">
          <template #default="{ row }">{{ row.lastWrongAt ? row.lastWrongAt.slice(0, 10) : '—' }}</template>
        </el-table-column>
        <el-table-column label="主要错因" min-width="150">
          <template #default="{ row }">{{ masteryCauses(row) }}</template>
        </el-table-column>
        <el-table-column label="错题" width="85">
          <template #default="{ row }">
            <el-button v-if="row.evidence.length" link type="primary"
                       @click="emit('open-evidence', row.name + ' · 近期错题', row.evidence)">查看</el-button>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>
      <p class="muted">
        状态按近 180 天作答的衰减加权正确率判定：低于 60% 为未掌握，60%–85% 为待巩固，达到 85% 且最近一次答对为已掌握。
        最近一次答错不足 14 天标记「粗心」，超过 45 天降为「遗忘」；最近错因为「概念不清」时降一档。
      </p>
    </template>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
