<script setup lang="ts">
import type { StudyEvidence, WeeklyPlan } from '@/api/exam'
import MathText from '@/components/MathText.vue'
import { reasonBody } from '@/utils/errorReason'

defineProps<{
  plan: WeeklyPlan | undefined
  planLoading: boolean
  planFailed: boolean
  canGeneratePlan: boolean
}>()
const emit = defineEmits<{
  (event: 'generate'): void
  (event: 'open-evidence', title: string, entries: StudyEvidence[]): void
}>()
</script>

<template>
  <section class="panel" v-loading="planLoading">
    <div class="section-head">
      <h3>接下来一周的学习计划</h3>
      <el-tag v-if="plan?.source === 'ai'" type="success">AI 学习计划</el-tag>
      <el-tag v-else-if="plan?.source === 'fallback'" type="info">按统计生成的建议</el-tag>
    </div>
    <template v-if="plan?.tasks.length">
      <div class="tasks">
        <article v-for="task in plan.tasks" :key="task.tier" class="task">
          <el-tag :type="task.tier === '基础' ? 'warning' : task.tier === '拓展' ? 'info' : 'primary'">{{ task.tier }}</el-tag>
          <h4><MathText :text="task.focus" /></h4>
          <p><MathText :text="task.action" /></p>
          <p v-if="task.basis" class="muted">
            原题错因 · <MathText :text="reasonBody(task.basis.replace(/^\s*错因\s*[：:]\s*/, ''))" />
          </p>
          <p class="muted">达标标准 · <MathText :text="task.success" /></p>
          <el-button v-if="task.evidence.length" link type="primary"
                     @click="emit('open-evidence', task.focus + ' · 练习依据', task.evidence)">查看练习依据</el-button>
        </article>
      </div>
    </template>
    <p v-else-if="planLoading || plan?.source === 'pending'" class="muted">正在根据作答统计生成计划…</p>
    <p v-else-if="!planFailed" class="muted">积累到可复盘的错题后，这里会生成有对应题目的练习计划。</p>
    <el-button v-if="canGeneratePlan && !planLoading && plan?.source !== 'insufficient'" link type="primary"
               @click="emit('generate')">生成 AI 计划</el-button>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
