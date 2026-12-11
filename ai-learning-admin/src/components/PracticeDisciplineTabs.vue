<script setup lang="ts">
import { practiceDisciplines } from '@/api/practiceSubjects'

const model = defineModel<string>({ required: true })
</script>

<template>
  <el-radio-group v-model="model" aria-label="按学科分类" class="practice-disciplines">
    <el-radio-button value="">全部学科</el-radio-button>
    <el-radio-button v-for="(label, code) in practiceDisciplines" :key="code" :value="code">
      {{ label }}
    </el-radio-button>
  </el-radio-group>
</template>

<style scoped>
.practice-disciplines { display: flex; flex-wrap: wrap; row-gap: 8px; margin-bottom: 16px; }
</style>
