<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { planTeacherOptions, saveTeacherAvailability, teacherAvailability } from '@/api/course'
import type { PlanTeacher, TeacherAvailabilityWindow } from '@/api/course'

const visible = ref(false)
const teachers = ref<PlanTeacher[]>([])
const selected = ref('')
const windows = ref<TeacherAvailabilityWindow[]>([])
const loading = ref(false)
const saving = ref(false)
const loaded = ref(false)
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

async function open() {
  selected.value = ''
  loaded.value = false
  visible.value = true
  loading.value = true
  try { teachers.value = (await planTeacherOptions()).data }
  catch { teachers.value = [] }
  finally { loading.value = false }
}

async function load(id: string) {
  loaded.value = false
  windows.value = []
  if (!id) return
  loading.value = true
  try {
    const { data } = await teacherAvailability(id)
    windows.value = data.map(window => ({ ...window, weekDay: Number(window.weekDay) }))
    loaded.value = true
  } catch { /* The request handler displays the error. */ }
  finally { loading.value = false }
}

async function save() {
  if (!loaded.value || saving.value) return
  if (windows.value.some(window => !window.startTime || !window.endTime || window.startTime >= window.endTime)) {
    ElMessage.warning('请检查每段的开始和结束时间')
    return
  }
  saving.value = true
  try {
    await saveTeacherAvailability(selected.value, windows.value)
    ElMessage.success('教师可用时段已保存')
    visible.value = false
  } catch { /* The request handler displays the error. */ }
  finally { saving.value = false }
}
</script>

<template>
  <el-button @click="open">设置教师可用时段</el-button>
  <el-dialog v-model="visible" title="教师可用时段" width="min(620px, 94vw)" :close-on-click-modal="false"
             :before-close="(done: () => void) => { if (!loading && !saving) done() }">
    <el-select v-model="selected" filterable :disabled="loading || saving" aria-label="选择授课教师"
               placeholder="选择授课教师" @change="load">
      <el-option v-for="teacher in teachers" :key="teacher.id"
                 :label="teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" :value="String(teacher.id)" />
    </el-select>
    <p>按北京时间每周重复。时段留空时，排课只核对已有冲突。</p>
    <div v-if="loaded" :aria-busy="saving">
      <div v-for="(window, index) in windows" :key="index" class="availability-window">
        <select v-model.number="window.weekDay" :aria-label="`第 ${index + 1} 段星期`" :disabled="saving">
          <option v-for="(day, i) in weekdays" :key="day" :value="i + 1">{{ day }}</option>
        </select>
        <input v-model="window.startTime" type="time" :aria-label="`第 ${index + 1} 段开始时间`" :disabled="saving" />
        <input v-model="window.endTime" type="time" :aria-label="`第 ${index + 1} 段结束时间`" :disabled="saving" />
        <el-button link type="danger" :disabled="saving" @click="windows.splice(index, 1)">移除</el-button>
      </div>
      <el-button :disabled="saving || windows.length >= 35"
                 @click="windows.push({ weekDay: 1, startTime: '09:00', endTime: '10:00' })">添加时段</el-button>
    </div>
    <template #footer>
      <el-button :disabled="loading || saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!loaded" :loading="saving" @click="save">保存时段</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.availability-window { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
</style>
