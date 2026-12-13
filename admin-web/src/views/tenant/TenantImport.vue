<script setup lang="ts">
import { useCsvImport } from '@/utils/useCsvImport'
import { ref, watch } from 'vue'
import { ElMessage, type UploadFile } from 'element-plus'
import { packagePage, type PackageInfo } from '@/api/package'
import { importInstitutions, type TenantCreateForm } from '@/api/tenant'
import { downloadCsvTemplate, readCsvRow } from '@/utils/importCsv'
import { validMobile, validEmail, validNewPassword, passwordHint } from '@/utils/registration'

const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ imported: [] }>()
const header = '机构名称,联系人,管理员手机号,初始密码,管理员姓名,联系邮箱,机构地址'
const packageId = ref<number>()
const packages = ref<PackageInfo[]>([])
const loadingPackages = ref(false)
const busy = ref(false)
const { file, records, error: fileError, checking } = useCsvImport(parse)

async function loadPackages() {
  loadingPackages.value = true
  try {
    const { data } = await packagePage({ pageNum: 1, pageSize: 100, status: 1 })
    packages.value = data.records.filter(option => Number(option.status) === 1)
  } catch { /* 请求层显示错误 */ }
  finally { loadingPackages.value = false }
}

watch(visible, open => {
  if (!open) return
  file.value = undefined
  packageId.value = undefined
  packages.value = []
  void loadPackages()
})

function parse(contents: string): TenantCreateForm[] {
  const [titles, ...lines] = contents.replace(/^\uFEFF/, '').split(/\r?\n/)
  const columns = readCsvRow(titles || '')
  if (columns.join(',') !== header) throw new Error('表头与模板不一致，请使用下载的模板')
  while (lines.length && !lines.at(-1)?.trim()) lines.pop()
  if (!lines.length || lines.length > 100) throw new Error('每次请填写 1 至 100 家机构')
  const phones = new Set<string>()
  return lines.map((line, index) => {
    try {
      const cells = readCsvRow(line)
      if (cells.length !== columns.length) throw new Error('应有 7 列，选填列可留空')
      const [name = '', contact = '', mobile = '', adminPassword = '', admin = '', email = '', address = ''] = cells
      const tenantName = name.trim()
      const contactName = contact.trim()
      const contactPhone = mobile.trim()
      const adminUserName = admin.trim()
      const contactEmail = email.trim()
      if (!tenantName || tenantName.length > 100) throw new Error('机构名称必填且最多 100 个字符')
      if (!contactName || contactName.length > 50) throw new Error('联系人必填且最多 50 个字符')
      if (adminUserName.length > 50) throw new Error('管理员姓名最多 50 个字符')
      if (!validMobile(contactPhone)) throw new Error('管理员手机号格式不正确')
      if (phones.has(contactPhone)) throw new Error('文件中管理员手机号重复')
      if (!validNewPassword(adminPassword)) throw new Error(passwordHint)
      if (!validEmail(contactEmail)) throw new Error('联系邮箱格式不正确')
      if (address.trim().length > 255) throw new Error('机构地址最多 255 个字符')
      phones.add(contactPhone)
      return { tenantName, contactName, contactPhone, adminPassword, adminUserName, contactEmail, address: address.trim() }
    } catch (error) {
      throw new Error(`第 ${index + 2} 行：${error instanceof Error ? error.message : '字段格式不正确'}`)
    }
  })
}

async function submit() {
  if (!records.value || !packageId.value || busy.value) return
  busy.value = true
  try {
    const rows = records.value
    await importInstitutions(packageId.value, rows)
    visible.value = false
    emit('imported')
    ElMessage.success(`已创建 ${rows.length} 家机构及对应管理员`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '机构导入失败')
  } finally { busy.value = false }
}
</script>

<template>
  <el-dialog v-model="visible" title="批量导入机构" width="min(92vw, 580px)" destroy-on-close
    :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
    <el-form label-width="104px" :disabled="busy">
      <el-form-item label="机构容量规格" required>
        <el-select v-model="packageId" filterable :loading="loadingPackages" placeholder="选择本批统一使用的规格">
          <el-option v-for="option in packages" :key="option.id" :label="option.packageName" :value="option.id!" />
        </el-select>
      </el-form-item>
      <p>下载模板，用 Excel 填写并另存为「CSV UTF-8」。机构名称、联系人、管理员手机号和初始密码必填。管理员姓名留空时沿用联系人姓名。</p>
      <p>每批最多 100 家，任一行出错时整批不创建。导入成功后，可在机构管理中确认合作模式。</p>
      <el-form-item label="导入文件">
        <el-space wrap>
          <el-button @click="downloadCsvTemplate('机构批量导入模板.csv', header)">下载模板</el-button>
          <el-upload accept=".csv" :auto-upload="false" :limit="1" :on-change="(upload: UploadFile) => { file = upload.raw }"
            :on-remove="() => { file = undefined }">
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
      <el-button type="primary" :loading="busy" :disabled="!packageId || !records" @click="submit">确认导入</el-button>
    </template>
  </el-dialog>
</template>
