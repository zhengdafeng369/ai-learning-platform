<script setup lang="ts">
import { useCsvImport } from '@/utils/useCsvImport'
import { computed, ref, watch } from 'vue'
import { ElMessage, type UploadFile } from 'element-plus'
import { downloadCsvTemplate, readCsvRow } from '@/utils/importCsv'
import { importStudents, type StudentImportRow } from '@/api/student'
import { importTeachers, type TeacherImportRow } from '@/api/teacher'
import { schoolSubjects, validMobile, validEmail, validIdCard, validNewPassword, passwordHint } from '@/utils/registration'

const props = defineProps<{
  kind: 'teacher' | 'student'
  grades?: readonly string[]
  platform: boolean
  institutionName: string
  institutions: { id: number | string; tenantName: string }[]
}>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ imported: [] }>()
const teacher = computed(() => props.kind === 'teacher')
const accountName = computed(() => teacher.value ? '教师' : '学生')
const legacyStudentHeader = '姓名,手机号,年级,初始密码'
const header = computed(() => teacher.value
  ? '姓名,手机号,科目,初始密码,邮箱,身份证号,基本工资（元）'
  : legacyStudentHeader + ',邮箱,身份证号')
const { file, records, error: fileError, checking } = useCsvImport(parse)
const tenantId = ref<string | number>()
const busy = ref(false)

watch(visible, show => {
  if (show) {
    file.value = undefined
    tenantId.value = undefined
  }
})

function download() {
  downloadCsvTemplate(accountName.value + '批量导入模板.csv', header.value)
}

function select(upload: UploadFile) {
  file.value = upload.raw
}


function parse(contents: string) {
  const [titles, ...lines] = contents.replace(/^\uFEFF/, '').split(/\r?\n/)
  const columns = readCsvRow(titles || '')
  const suppliedHeader = columns.join(',')
  if (suppliedHeader !== header.value && (teacher.value || suppliedHeader !== legacyStudentHeader))
    throw new Error('表头与模板不一致，请使用下载的模板')
  while (lines.length && !lines.at(-1)?.trim()) lines.pop()
  const records = []
  const phones = new Set<string>()
  for (const [index, line] of lines.entries()) {
    try {
      const cells = readCsvRow(line)
      if (cells.length !== columns.length) throw new Error(`应有 ${columns.length} 列，选填列可留空`)
      const [name = '', mobile = '', course = '', password = '', address = '', identity = '', salary = ''] = cells
      const userName = name.trim()
      const phone = mobile.trim()
      const subject = course.trim()
      const email = address.trim()
      const idCard = identity.trim()
      const baseSalary = salary.trim()
      if (!userName || userName.length > 50) throw new Error('姓名必填且最多 50 个字符')
      if (!validMobile(phone)) throw new Error('手机号格式不正确')
      if (phones.has(phone)) throw new Error('文件中手机号重复')
      if (teacher.value && !schoolSubjects.includes(subject)) throw new Error('请填写说明中列出的科目')
      if (!teacher.value && subject && !props.grades?.includes(subject)) throw new Error('请填写说明中列出的年级')
      if (!validNewPassword(password)) throw new Error(passwordHint)
      if (!validEmail(email)) throw new Error('邮箱格式不正确')
      if (!validIdCard(idCard)) throw new Error('身份证号格式不正确')
      if (baseSalary && (!/^[0-9]{1,10}$/.test(baseSalary) || Number(baseSalary) > 2147483647)) {
        throw new Error('基本工资须为非负整数，单位为元')
      }
      phones.add(phone)
      records.push({ userName, phone, password, email: email || undefined, idCard: idCard || undefined, subject, baseSalary: Number(baseSalary || 0) })
    } catch (error) {
      const reason = error instanceof Error ? error.message : '字段格式不正确'
      throw new Error(`第 ${index + 2} 行：${reason}`)
    }
  }
  if (!records.length || records.length > 100) throw new Error(`每次请填写 1 至 100 条${accountName.value}记录`)
  return records
}

async function submit() {
  if (!records.value || busy.value || (props.platform && !tenantId.value)) return
  busy.value = true
  try {
    const rows = records.value
    const institution = props.platform ? tenantId.value : undefined
    if (teacher.value) {
      const batch: TeacherImportRow[] = rows.map(({ subject, baseSalary, ...row }) => ({ ...row, teacherInfo: { subject, baseSalary } }))
      await importTeachers(batch, institution)
    } else {
      const batch: StudentImportRow[] = rows.map(({ subject, baseSalary: _baseSalary, ...row }) => ({ ...row, grade: subject || undefined, tenantId: institution }))
      await importStudents(batch)
    }
    visible.value = false
    emit('imported')
    ElMessage.success(`已创建 ${rows.length} 名机构${accountName.value}`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : accountName.value + '导入失败')
  } finally { busy.value = false }
}
</script>

<template>
  <el-dialog v-model="visible" :title="'批量导入' + accountName" width="min(92vw, 580px)" destroy-on-close
    :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
    <el-form label-width="84px" :disabled="busy">
      <el-form-item label="所属机构" required>
        <el-select v-if="platform" v-model="tenantId" filterable placeholder="选择本批所属机构">
          <el-option v-for="org in institutions" :key="org.id" :label="org.tenantName" :value="org.id" />
        </el-select>
        <span v-else>{{ institutionName }}</span>
      </el-form-item>
      <p>下载模板，用 Excel 填写后另存为「CSV UTF-8」。姓名、手机号{{ teacher ? '、科目' : '' }}和初始密码必填，其他列可留空。手机号和身份证号列建议设为文本。</p>
      <p>{{ teacher ? '科目可填' + schoolSubjects.join('、') : '年级可留空，填写时使用' + (grades ?? []).join('、') }}。每次最多 100 名，任一行出错时整批不创建。</p>
      <el-form-item label="导入文件">
        <el-space wrap>
          <el-button @click="download">下载模板</el-button>
          <el-upload accept=".csv" :auto-upload="false" :limit="1" :on-change="select" :on-remove="() => { file = undefined }">
            <el-button>选择 CSV 文件</el-button>
          </el-upload>
          <p v-if="checking" role="status">正在本地检查 CSV…</p>
          <el-alert v-if="fileError" :title="fileError" type="error" :closable="false" />
          <p v-if="records">已通过本地校验，共 {{ records.length }} 条</p>
        </el-space>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="busy" :disabled="!records || (platform && !tenantId)" @click="submit">确认导入</el-button>
    </template>
  </el-dialog>
</template>
