<script setup lang="ts">
import { computed, onActivated, onMounted, ref, watch } from 'vue'
import { getOpenPracticeSubjects } from '@/api/aiRuntime'
import { practiceDisciplinesForSubjects } from '@/api/practiceSubjects'

const model = defineModel<string>({ required: true })
const openSubjects = ref<string[]>([])
const loading = ref(false)

const disciplines = computed(() => practiceDisciplinesForSubjects(openSubjects.value))

async function refreshOpenSubjects() {
  if (loading.value) return
  loading.value = true
  try {
    const response = await getOpenPracticeSubjects()
    openSubjects.value = Array.isArray(response.data) ? response.data : []
  } catch {
    openSubjects.value = []
  } finally {
    loading.value = false
  }
}

watch(disciplines, allowed => {
  if (model.value && !Object.prototype.hasOwnProperty.call(allowed, model.value)) model.value = ''
})

onMounted(refreshOpenSubjects)
onActivated(refreshOpenSubjects)
</script>

<template>
  <el-radio-group v-model="model" aria-label="按学科分类" class="practice-disciplines">
    <el-radio-button value="">全部学科</el-radio-button>
    <el-radio-button v-for="(label, code) in disciplines" :key="code" :value="code">
      {{ label }}
    </el-radio-button>
  </el-radio-group>
</template>

<style scoped>
.practice-disciplines { display: flex; flex-wrap: wrap; row-gap: 8px; margin-bottom: 16px; }
</style>
