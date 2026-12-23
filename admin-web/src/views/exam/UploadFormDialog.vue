<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import type { FormInstance, FormRules, UploadUserFile } from 'element-plus'
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import PageListEditor from '@/components/documentScanner/PageListEditor.vue'
import { uploadScan } from '@/components/documentScanner/uploadScan'
import PracticeSubjectSelect from '@/components/PracticeSubjectSelect.vue'
import type { PracticeSchoolStage } from '@/api/practiceSubjects'
import UploadImageFeedback from './UploadImageFeedback.vue'
import type { UploadFormState } from './usePracticeUpload'

const props = defineProps<{
  form: UploadFormState
  uploading: boolean
  uploadStatus: string
  draftBusy: boolean
  needsFeaturePurchase: boolean
  canSubmit: boolean
  accountId: string
  checking: boolean
  issues: string[]
  imageErrors: string[]
  tooLarge: boolean
}>()

const emit = defineEmits<{
  submit: []
  'store-draft': []
  'restore-draft': []
  'clear-draft': []
}>()

const visible = defineModel<boolean>({ required: true })
const stage = defineModel<PracticeSchoolStage | ''>('stage', { required: true })

const uploadFormRef = ref<FormInstance>()
const paperInput = ref<HTMLInputElement>()
const answerInput = ref<HTMLInputElement>()
const paperScanner = ref<InstanceType<typeof DocumentScanner>>()
const answerScanner = ref<InstanceType<typeof DocumentScanner>>()
/** 扫描页插入位置：为空表示追加到末尾。 */
const paperInsertAt = ref<number | null>(null)
const answerInsertAt = ref<number | null>(null)
const preview = ref<{ url: string; title: string } | null>(null)

const uploadRules: FormRules = {
  examTime: [{ required: true, message: '请选择考试时间', trigger: 'change' }],
  title: [{ required: true, message: '请输入试卷名称', trigger: 'blur' }],
  subject: [{ required: true, message: '请选择学科', trigger: 'change' }],
  paperFiles: [
    {
      validator: (_rule, value, callback) => {
        if (!value || value.length === 0) {
          callback(new Error('请至少上传一张试卷图片'))
        } else {
          callback()
        }
      },
      trigger: 'change'
    }
  ]
}

function closePaperPreview() {
  if (preview.value) URL.revokeObjectURL(preview.value.url)
  preview.value = null
}

function previewPage(file: UploadUserFile | undefined, title: string) {
  if (!file?.raw) return
  closePaperPreview()
  preview.value = { url: URL.createObjectURL(file.raw), title }
}

onUnmounted(closePaperPreview)

/** 直接选择本地图片，追加到列表末尾，复用扫描件的上传列表与校验逻辑。 */
function addLocalFiles(event: Event, target: UploadUserFile[]) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  for (const file of files) {
    if (!file.type.startsWith('image/')) continue
    target.push(uploadScan(file))
  }
}

/** 打开扫描弹窗；at 为空表示追加，否则把扫描结果插入到该位置。 */
function openScanner(
  scanner: InstanceType<typeof DocumentScanner> | undefined,
  section: 'paper' | 'answer',
  at: number | null,
) {
  if (!scanner) return
  if (section === 'paper') paperInsertAt.value = at
  else answerInsertAt.value = at
  scanner.open()
}

/** 扫描完成：按打开时的插入位置写入列表，避免中间插入时顺序错乱。 */
function addScanned(files: File[], target: UploadUserFile[], section: 'paper' | 'answer') {
  const slot = section === 'paper' ? paperInsertAt : answerInsertAt
  const at = slot.value
  slot.value = null
  const items = files.map(uploadScan)
  if (at == null) {
    target.push(...items)
    return
  }
  target.splice(Math.min(at, target.length), 0, ...items)
}

// 校验通过后交给页面提交：校验失败（含图片未就绪）时不发起上传。
async function submit() {
  if (!uploadFormRef.value || props.uploading || !props.canSubmit) return
  await uploadFormRef.value.validate(async (valid) => {
    if (!valid) return
    emit('submit')
  })
}
</script>

<template>
  <el-dialog v-model="visible" title="上传试卷" width="min(700px, 94vw)" :close-on-click-modal="false"
    :close-on-press-escape="!uploading" :show-close="!uploading" destroy-on-close>
    <el-form
        ref="uploadFormRef"
        class="mobile-paper-form"
        :model="form"
        :rules="uploadRules"
        :disabled="uploading"
        label-width="100px"
    >
      <el-form-item label="试卷名称" prop="title">
        <el-input
            v-model="form.title"
            placeholder="如：2026年第一学期 第一次月考 数学"
            maxlength="100"
            show-word-limit
        />
      </el-form-item>

      <el-form-item label="考试时间" prop="examTime">
        <ExamTimeInput v-model="form.examTime" :disabled="uploading" />
      </el-form-item>

      <el-form-item label="学段与科目" prop="subject">
        <PracticeSubjectSelect v-model="form.subject" v-model:stage="stage" />
      </el-form-item>

      <!-- ====== 试卷图片（必填） ====== -->
      <el-form-item label="试卷图片" prop="paperFiles" required>
        <div class="upload-source-bar">
          <DocumentScanner ref="paperScanner" :show-trigger="false" :disabled="uploading" :capacity="Infinity"
            @confirm="files => addScanned(files, form.paperFiles, 'paper')"
            @close="paperInsertAt = null" />
          <el-button type="primary" plain :disabled="uploading"
            @click="openScanner(paperScanner, 'paper', null)">拍照扫描</el-button>
          <el-button :disabled="uploading" @click="paperInput?.click()">上传本地图片</el-button>
          <input ref="paperInput" type="file" accept=".jpg,.jpeg,.png,.bmp,image/*" multiple hidden
            @change="addLocalFiles($event, form.paperFiles)" />
          <span class="upload-tip">支持多张，单张不超过 5 MB</span>
        </div>
        <PageListEditor v-model:files="form.paperFiles" :disabled="uploading"
          @preview="previewPage($event, '试卷页预览')"
          @insert-scan="at => openScanner(paperScanner, 'paper', at)" />
        <div v-if="form.paperFiles.length" class="upload-count">
          已选择 {{ form.paperFiles.length }} 张试卷图片
        </div>
      </el-form-item>

      <!-- ====== 答题卡图片（可选） ====== -->
      <el-form-item label="答题卡图片">
        <div class="upload-source-bar">
          <DocumentScanner ref="answerScanner" :show-trigger="false" :disabled="uploading" :capacity="Infinity"
            @confirm="files => addScanned(files, form.answerFiles, 'answer')"
            @close="answerInsertAt = null" />
          <el-button type="primary" plain :disabled="uploading"
            @click="openScanner(answerScanner, 'answer', null)">拍照扫描</el-button>
          <el-button :disabled="uploading" @click="answerInput?.click()">上传本地图片</el-button>
          <input ref="answerInput" type="file" accept=".jpg,.jpeg,.png,.bmp,image/*" multiple hidden
            @change="addLocalFiles($event, form.answerFiles)" />
          <span class="upload-tip">选填，支持多张，单张不超过 5 MB</span>
        </div>
        <PageListEditor v-model:files="form.answerFiles" :disabled="uploading"
          @preview="previewPage($event, '答题卡页预览')"
          @insert-scan="at => openScanner(answerScanner, 'answer', at)" />
        <div v-if="form.answerFiles.length" class="upload-count">
          已选择 {{ form.answerFiles.length }} 张答题卡图片
        </div>
        <div class="upload-hint">
          答题卡可选，若无独立答题卡可不上传
        </div>
      </el-form-item>
      <UploadImageFeedback :checking="checking" :issues="issues" :errors="imageErrors" :too-large="tooLarge" />
    </el-form>

    <template #footer>
      <el-button v-if="accountId" :disabled="uploading || draftBusy" @click="emit('store-draft')">保存草稿</el-button>
      <el-button v-if="accountId" :disabled="uploading || draftBusy" @click="emit('restore-draft')">恢复草稿</el-button>
      <el-button v-if="accountId" :disabled="uploading || draftBusy" @click="emit('clear-draft')">放弃草稿</el-button>
      <el-button :disabled="uploading" @click="visible = false">取消</el-button>
      <el-tooltip :disabled="!needsFeaturePurchase" content="上传批改需要单独购买" placement="top">
        <span :tabindex="needsFeaturePurchase ? 0 : undefined"><el-button type="primary" :loading="uploading" :disabled="needsFeaturePurchase || !canSubmit || draftBusy" @click="submit">{{ uploadStatus || '确认上传' }}</el-button></span>
      </el-tooltip>
    </template>
  </el-dialog>
  <el-dialog v-if="preview" :model-value="true" :title="preview.title" width="min(700px, 94vw)"
    append-to-body @update:model-value="closePaperPreview">
    <img :src="preview.url" :alt="preview.title" style="display: block; max-width: 100%; margin: auto" />
  </el-dialog>
</template>

<style scoped>
.upload-source-bar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; width: 100%; }
.upload-tip { font-size: 12px; color: #999; }
.upload-count { width: 100%; margin-top: 8px; font-size: 13px; color: #67c23a; }
.upload-hint { width: 100%; margin-top: 4px; font-size: 12px; color: #999; }
</style>
