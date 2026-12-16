<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { practiceSubjects } from '@/api/practiceSubjects'
import ReportHero from './components/ReportHero.vue'
import ReportPerformanceSection from './components/ReportPerformanceSection.vue'
import ReportTrendSection from './components/ReportTrendSection.vue'
import ReportFocusCards from './components/ReportFocusCards.vue'
import { useSharedReport } from './composables/useSharedReport'
import { useSharedReportFollowup } from './composables/useSharedReportFollowup'
import { useReportImageExport } from './composables/useReportImageExport'
import {
  accuracy, actionPointOf, actionScriptOf, baselineCellsOf, baselineConclusionOf,
  parentTipsOf, prioritiesOf, weakPointsOf,
} from './parentReportFormat'

const subjectLabels: Record<string, string> = practiceSubjects
const {
  studentName, period, report, loading, failed, token, code, pdfUrl, periodLabel, periodShort, load,
} = useSharedReport()

const hasResults = computed(() => Boolean(report.value?.current?.graded))
const assessed = computed(() => (report.value?.current.graded || 0) + (report.value?.current.blank || 0))
const currentRate = computed(() => accuracy(report.value?.current.correct || 0, assessed.value))
const subjectRows = computed(() => (report.value?.subjectResults || [])
  .filter(row => (row.graded || 0) + (row.blank || 0) > 0))
const trendWeeks = computed(() => (report.value?.weeklyTrend || []).map(item => {
  const total = (item.graded || 0) + (item.blank || 0)
  return { label: item.from.slice(5), overall: total ? Math.round(item.correct / total * 100) : null, subject: null }
}))
const causes = computed(() => (report.value?.causes || []).filter(cause => cause.current > 0)
  .sort((a, b) => b.current - a.current).slice(0, 5))
/** 基线对比：与教师端同一块内容，班均不可用时标注样本不足。 */
const baselineCells = computed(() => baselineCellsOf(report.value?.baseline, periodShort.value))
const baselineConclusion = computed(() => baselineConclusionOf(report.value?.baseline))
const weakPoints = computed(() => weakPointsOf(report.value))
const priorities = computed(() => prioritiesOf(report.value))
const tips = computed(() => parentTipsOf(weakPoints.value))
/** 「今晚 15 分钟」行动卡：分享页无登录态，题目只作为文字列表展示。 */
const actionPoint = computed(() => actionPointOf(weakPoints.value, priorities.value))
const actionQuestions = computed(() => (actionPoint.value?.evidence || []).slice(0, 3))
const actionScript = computed(() => actionScriptOf(actionPoint.value, actionQuestions.value))
const statusText = computed(() => {
  if (!hasResults.value) return `本${periodLabel.value.replace('报', '')}还没有足够的批改结果`
  const current = assessed.value ? (report.value?.current.correct || 0) / assessed.value : 0
  const previousTotal = (report.value?.previous.graded || 0) + (report.value?.previous.blank || 0)
  const previous = previousTotal ? (report.value?.previous.correct || 0) / previousTotal : null
  if (previous == null) return '本次报告已生成，可先关注下方重点问题。'
  const change = Math.round((current - previous) * 100)
  if (change >= 5) return '本期表现有进步，继续保持练习节奏。'
  if (change <= -5) return '本期需要重点巩固，建议按计划完成复习。'
  return '本期表现相对稳定，建议继续巩固薄弱环节。'
})
function printReport() { window.print() }

const heroEyebrow = computed(() => `LEARNING REPORT · ${periodLabel.value}`)
const heroSub = computed(() => {
  const data = report.value
  if (!data) return ''
  return `${data.current.from} — ${data.current.to}　数据截至 ${data.latestAnswerDate || data.current.to}`
})

/** 保存长图：分享页没有教师态，二维码直接用当前地址，保持 code / token 不变。 */
const { sheetRef, exporting, saveReportImage } = useReportImageExport({
  fileName: () => `报告_${studentName.value || '学生'}_${periodShort.value}.png`,
  title: () => `${studentName.value || '学生'} · ${periodLabel.value}`,
  cutoff: () => report.value?.latestAnswerDate || undefined,
  qrText: () => location.href,
})

const {
  followupState, draftLimit, draft, actionSubmitting, actionNotice, actionError,
  reviewChoices, reviewResult, reviewText, reviewSubmitting, reviewNotice, reviewError,
  historyOpen, historyLoading, historyError, history, resultLabel, resultTone, quickPresets,
  markViewed, submitAction, submitReview, toggleHistory,
} = useSharedReportFollowup({
  code, token, pointName: () => (weakPoints.value[0] || priorities.value[0])?.name,
})

onMounted(() => {
  void load(() => { void markViewed() })
})
</script>

<template>
  <main class="parent-report share-page" v-loading="loading">
    <div class="share-toolbar no-export">
      <span>由老师分享，仅供查看 · <router-link to="/report/access">家长入口</router-link></span>
      <div>
        <el-button v-if="report" :loading="exporting" @click="saveReportImage">保存长图</el-button>
        <a v-if="report" class="pdf-link" :href="pdfUrl" target="_blank" rel="noopener">下载 PDF</a>
        <el-button v-if="report" @click="printReport">打印</el-button>
      </div>
    </div>

    <el-alert v-if="failed" :title="failed" type="error" :closable="false" />

    <article v-if="report" ref="sheetRef" class="report-sheet">
      <ReportHero :report="report" :eyebrow="heroEyebrow" :title="studentName || '学生'"
        :sub="heroSub" :rate="currentRate" />

      <section class="report-section">
        <div class="section-head"><span class="index">01</span><h2>学习结论</h2></div>
        <div class="verdict">
          <p class="verdict-main">{{ statusText }}</p>
          <p>本期完成 {{ report.current.papers }} 次练习，共 {{ assessed }} 道题纳入结果分析，题目正确率为 {{ currentRate }}。</p>
          <div class="verdict-hint">
            <strong>家长先看这里</strong>
            <span>优先关注下方的重点问题与复习计划，不要只看单次正确率。</span>
          </div>
        </div>

        <div v-if="actionPoint" class="action-card">
          <div class="action-head">
            <span class="action-badge">ACTION</span>
            <h3>今晚 15 分钟</h3>
            <p>建议今晚 15 分钟内完成</p>
          </div>
          <div class="action-body">
            <p class="action-point">本次重点知识点 · <b>{{ actionPoint.name }}</b></p>
            <p class="action-script">{{ actionScript }}</p>
            <ol v-if="actionQuestions.length" class="action-list">
              <li v-for="(question, index) in actionQuestions" :key="`${question.practiceId}-${question.questionId}`"
                class="action-question">
                <span class="action-no">{{ String(index + 1).padStart(2, '0') }}</span>
                <span class="action-title">{{ question.title }}</span>
                <span class="action-qno">第 {{ question.questionNo }} 题</span>
              </li>
            </ol>
            <p class="action-foot">原题需老师在系统中打开，家长可先按上面的说法陪孩子复述一遍。</p>
          </div>
        </div>
        <div v-else-if="hasResults" class="action-card">
          <div class="action-head">
            <span class="action-badge">ACTION</span>
            <h3>今晚 15 分钟</h3>
            <p>建议今晚 15 分钟内完成</p>
          </div>
          <div class="action-body">
            <p class="action-script">本周期未发现明显薄弱点，可以让孩子挑 1 道拓展题练手，保持手感。</p>
          </div>
        </div>
      </section>

      <ReportPerformanceSection :report="report" :subject-labels="subjectLabels" :subject-rows="subjectRows"
        :baseline-cells="baselineCells" :baseline-conclusion="baselineConclusion" />

      <ReportTrendSection :weeks="trendWeeks" />

      <section class="report-section">
        <div class="section-head"><span class="index">04</span><h2>诊断</h2></div>
        <div class="block" v-if="causes.length">
          <h3>主要错因</h3>
          <table>
            <thead><tr><th>错因</th><th>本期</th><th>上期</th></tr></thead>
            <tbody><tr v-for="cause in causes" :key="cause.name"><td>{{ cause.name }}</td><td><b>{{ cause.current }}</b></td><td>{{ cause.previous }}</td></tr></tbody>
          </table>
        </div>
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">05</span><h2>重点与行动</h2></div>
        <ReportFocusCards :points="weakPoints" :subject-labels="subjectLabels" />
        <div class="block">
          <h3>家长可以这样配合</h3>
          <div class="plan-box">
            <ol><li v-for="tip in tips" :key="tip">{{ tip }}</li></ol>
          </div>
        </div>
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">06</span><h2>本周约定</h2></div>

        <div class="followup-card">
          <div class="action-head">
            <span class="action-badge">AGREEMENT</span>
            <h3>本周约定</h3>
            <p>和孩子定一个这周能一起完成的小目标</p>
          </div>
          <div class="followup-body">
            <div class="followup-quick no-export">
              <button v-for="preset in quickPresets" :key="preset" type="button" class="followup-quick-item"
                @click="draft = preset">{{ preset }}</button>
            </div>
            <div class="followup-input no-export">
              <textarea v-model="draft" :maxlength="draftLimit" rows="3"
                placeholder="例如：每天陪孩子做 2 道分数题，做完让他口述思路"></textarea>
              <span class="followup-count">{{ draft.length }}/{{ draftLimit }}</span>
            </div>
            <div class="followup-actions no-export">
              <button type="button" class="followup-submit" :disabled="actionSubmitting || !draft.trim()"
                @click="submitAction">{{ actionSubmitting ? '提交中…' : '提交约定' }}</button>
              <span v-if="actionNotice" class="followup-msg ok">{{ actionNotice }}</span>
              <span v-if="actionError" class="followup-msg error">{{ actionError }}</span>
            </div>
            <p v-if="followupState?.action" class="followup-receipt">
              已提交 · {{ followupState.action.at }}<br>{{ followupState.action.text }}
            </p>
          </div>
        </div>

        <div v-if="period === 'week'" class="followup-card">
          <div class="action-head">
            <span class="action-badge">REVIEW</span>
            <h3>周末回顾</h3>
            <p>这周的约定完成得怎么样？</p>
          </div>
          <div class="followup-body">
            <div class="followup-choices no-export">
              <button v-for="choice in reviewChoices" :key="choice.value" type="button"
                :class="['followup-choice', { active: reviewResult === choice.value }]"
                @click="reviewResult = choice.value">{{ choice.label }}</button>
            </div>
            <div class="followup-input no-export">
              <textarea v-model="reviewText" :maxlength="draftLimit" rows="2"
                placeholder="一句话记下这周的情况（可不填）"></textarea>
              <span class="followup-count">{{ reviewText.length }}/{{ draftLimit }}</span>
            </div>
            <div class="followup-actions no-export">
              <button type="button" class="followup-submit" :disabled="reviewSubmitting || !reviewResult"
                @click="submitReview">{{ reviewSubmitting ? '提交中…' : '提交回顾' }}</button>
              <span v-if="reviewNotice" class="followup-msg ok">{{ reviewNotice }}</span>
              <span v-if="reviewError" class="followup-msg error">{{ reviewError }}</span>
            </div>
            <p v-if="followupState?.review" class="followup-receipt">
              <span :class="['followup-result', resultTone(followupState.review.result)]">{{
                resultLabel(followupState.review.result) }}</span>
              · {{ followupState.review.at }}<template v-if="followupState.review.text"><br>{{ followupState.review.text }}</template>
            </p>
          </div>
        </div>

        <div class="followup-history no-export">
          <button type="button" class="followup-history-toggle" @click="toggleHistory">
            <span>{{ historyOpen ? '收起历史约定' : '历史约定（近 8 次）' }}</span>
            <span class="followup-history-arrow">{{ historyOpen ? '▲' : '▼' }}</span>
          </button>
          <div v-if="historyOpen" class="followup-history-body">
            <p v-if="historyLoading" class="followup-empty">正在加载…</p>
            <p v-else-if="historyError" class="followup-msg error">{{ historyError }}</p>
            <template v-else-if="history">
              <p v-if="history.items.length" class="followup-history-summary">
                近 {{ history.windowDays }} 天 · 已读 {{ history.summary.viewed }}/{{ history.summary.periods }}
                · 约定 {{ history.summary.actioned }} · 回顾 {{ history.summary.reviewed }}<template
                  v-if="history.summary.doneRate != null"> · 完成率 {{ history.summary.doneRate }}%</template>
              </p>
              <ul v-if="history.items.length" class="followup-item-list">
                <li v-for="item in history.items" :key="`${item.periodKey}-${item.subject}`" class="followup-item">
                  <div class="followup-item-head">
                    <b>{{ item.periodLabel }}</b>
                    <span class="followup-item-subject">{{ item.subjectName }}</span>
                    <span :class="['followup-result', resultTone(item.review?.result)]">{{
                      resultLabel(item.review?.result) }}</span>
                  </div>
                  <p class="followup-item-text">{{ item.action?.text || '这个周期没有写下约定' }}</p>
                  <small v-if="item.review?.text" class="followup-item-note">{{ item.review.text }}</small>
                </li>
              </ul>
              <p v-else class="followup-empty">还没有历史约定，本周可以先定一个</p>
            </template>
          </div>
        </div>
      </section>

      <section class="data-note">
        <strong>报告说明</strong>
        <p>报告只使用已完成批改的题目。未作答会计入结果，作答证据不足的题目单独标记，不直接作为孩子能力判断。</p>
      </section>
    </article>
  </main>
</template>

<style scoped src="@/styles/report-sheet.css"></style>

<style scoped>
.share-page { padding-top: 18px; }
.share-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
  padding: 10px 12px;
  background: #fff;
  border: 1px solid #e4ebf1;
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, .04);
  color: #64748b;
  font-size: 12.5px;
}
.share-toolbar > div { display: flex; gap: 8px; align-items: center; }
.share-toolbar a { color: #0e7490; text-decoration: none; }
.share-toolbar a:hover { text-decoration: underline; }
.pdf-link { display: inline-flex; align-items: center; height: 32px; padding: 0 15px; border: 1px solid #dcdfe6; border-radius: 4px; color: #0b3540; text-decoration: none; font-size: 14px; background: #fff; }
.share-toolbar a.pdf-link:hover { border-color: #0e7490; color: #0e7490; text-decoration: none; }
@media print {
  .share-toolbar { display: none !important; }
}
</style>
