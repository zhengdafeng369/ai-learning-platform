<script setup lang="ts">
import { onActivated, ref } from 'vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { classPaperReports, type ClassPaperReport } from '@/api/classPapers'

const className = ref('')
const rows = ref<ClassPaperReport[]>([])
const loading = ref(false)
const failed = ref(false)
let request = 0

async function load() {
  const id = ++request
  loading.value = true
  failed.value = false
  try {
    const { data } = await classPaperReports(className.value.trim() || undefined)
    if (id === request) rows.value = data
  } catch {
    if (id === request) failed.value = true
  } finally {
    if (id === request) loading.value = false
  }
}

const questionTypes: Record<number, string> = { 1: '单选', 2: '多选', 3: '判断', 4: '填空', 5: '解答' }

function accuracy(row: Pick<ClassPaperReport, 'correct' | 'wrong'>) {
  const total = Number(row.correct) + Number(row.wrong)
  return total ? `${Math.round(100 * Number(row.correct) / total)}%（${row.correct}/${total}）` : '—'
}
onActivated(load)
</script>

<template>
  <section class="role-workspace">
    <WorkspacePageHeader title="班级试卷报告" description="查看近期已发布的班级试卷、交卷进度和逐题正确率。" />
    <el-card shadow="never">
      <el-form inline @submit.prevent="load">
        <el-form-item label="班级">
          <el-input v-model="className" clearable />
        </el-form-item>
        <el-button type="primary" native-type="submit">查询</el-button>
      </el-form>
      <el-alert v-if="failed" title="班级试卷报告加载失败" type="error" :closable="false" />
      <el-table v-else v-loading="loading" :data="rows" empty-text="暂无已发布的班级试卷">
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="class-paper-breakdown">
              <p v-if="row.questionTypes?.length">
                <strong>题型正确率</strong>
                <span v-for="item in row.questionTypes" :key="item.type">
                  {{ questionTypes[Number(item.type)] || '其他' }} {{ accuracy(item) }}
                </span>
              </p>
              <p v-if="row.commonMistakes?.length">
                <strong>共性错题</strong>
                <span v-for="item in row.commonMistakes" :key="item.questionNo">第 {{ item.questionNo }} 题 · {{ item.wrong }} 人次</span>
              </p>
              <p v-if="!row.questionTypes?.length">暂无逐题统计。</p>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="className" label="班级" min-width="110" />
        <el-table-column prop="title" label="试卷" min-width="160" />
        <el-table-column label="已交 / 应交" min-width="100">
          <template #default="{ row }">{{ row.submitted }} / {{ row.assigned }}</template>
        </el-table-column>
        <el-table-column prop="completed" label="已批改" width="95" />
        <el-table-column prop="partial" label="部分可判定" width="110" />
        <el-table-column prop="failed" label="批改失败" width="95" />
        <el-table-column label="正确率" min-width="120">
          <template #default="{ row }">{{ accuracy(row) }}</template>
        </el-table-column>
      </el-table>
    </el-card>
  </section>
</template>

<style scoped>
.class-paper-breakdown { padding: 4px 20px; }
.class-paper-breakdown span { display: inline-block; margin: 4px 0 4px 14px; }
</style>
