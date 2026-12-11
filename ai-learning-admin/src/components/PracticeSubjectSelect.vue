<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { practiceSchoolStages, practiceSchoolStage, practiceSubjectsForStage } from '@/api/practiceSubjects'
import type { PracticeSchoolStage } from '@/api/practiceSubjects'

import { getOpenPracticeSubjects } from '@/api/aiRuntime'
const props = defineProps<{ filter?: boolean }>()
const enabled = ref<string[]>([])
const ready = ref(false)
const loading = ref(false)
const subject = defineModel<string>({ required: true })
const stage = defineModel<PracticeSchoolStage | ''>('stage', { required: true })

async function refreshOpenSubjects() {
  if (props.filter || loading.value) return
  loading.value = true
  try {
    enabled.value = (await getOpenPracticeSubjects()).data
    ready.value = true
  } catch {
    enabled.value = []
    ready.value = false
  } finally {
    loading.value = false
  }
}
onMounted(refreshOpenSubjects)

const options = computed(() => practiceSubjectsForStage(stage.value)
  .filter(([code]) => props.filter || enabled.value.includes(code)))

const visibleStages = computed(() => Object.entries(practiceSchoolStages)
  .filter(([code]) => props.filter || enabled.value.some(subjectCode => practiceSchoolStage(subjectCode) === code)))

watch([subject, enabled, ready, stage], () => {
  if (!props.filter && ready.value && stage.value && !visibleStages.value.some(([code]) => code === stage.value)) {
    stage.value = ''
    subject.value = ''
  }
  if (!props.filter && ready.value && subject.value && !enabled.value.includes(subject.value)) subject.value = ''
}, { flush: 'post' })

watch(subject, value => {
  if (value) stage.value = practiceSchoolStage(value)
}, { immediate: true })

function changeStage(value: string) {
  if (practiceSchoolStage(subject.value) !== value) subject.value = ''
}
</script>

<template>
  <div class="subject-select">
    <el-select v-model="stage" aria-label="学段"  :placeholder="!props.filter && ready && !visibleStages.length ? '暂无开放学段' : '选择学段'" @change="changeStage" @visible-change="$event && refreshOpenSubjects()">
      <el-option v-if="props.filter" label="全部学段" value="" />
      <el-option v-for="[code, label] in visibleStages" :key="code" :label="label" :value="code" />
    </el-select>
    <el-select v-model="subject" aria-label="科目" :disabled="!stage || (!props.filter && !ready)" @visible-change="$event && refreshOpenSubjects()"
               :placeholder="props.filter ? '全部科目' : stage && ready && !options.length ? '该学段暂无开放科目' : '选择已开放科目'">
      <el-option v-if="props.filter && stage" label="全部科目" value="" />
      <el-option v-for="[code, label] in options" :key="code" :label="label" :value="code" />
    </el-select>
  </div>
</template>

<style scoped>
.subject-select { display: flex; flex-wrap: wrap; gap: 8px; width: 100%; }
.subject-select :deep(.el-select) { width: 132px; }
</style>
