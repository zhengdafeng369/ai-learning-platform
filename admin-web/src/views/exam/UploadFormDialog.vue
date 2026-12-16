<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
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
const paperPreview = ref('')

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
  if (paperPreview.value) URL.revokeObjectURL(paperPreview.value)
  paperPreview.value = ''
}

function previewPaperPage(image: File) {
  closePaperPreview()
  paperPreview.value = URL.createObjectURL(image)
}

onUnmounted(closePaperPreview)

function movePaperPage(index: number, offset: number) {
  const [page] = props.form.paperFiles.splice(index, 1)
  props.form.paperFiles.splice(index + offset, 0, page)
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
        <DocumentScanner :disabled="uploading" :capacity="Infinity" @scanned="form.paperFiles.push(uploadScan($event))" />
        <el-upload
            v-model:file-list="form.paperFiles"
            :auto-upload="false"
            multiple
            drag
            accept=".jpg,.jpeg,.png,.bmp"
            :on-remove="() => {}"
        >
          <div style="padding: 30px 0">
            <el-icon :size="40" color="#409eff"><UploadFilled /></el-icon>
            <div style="margin-top: 12px; color: #606266;">
              拖拽或点击上传试卷图片（支持多张）
            </div>
            <div style="font-size: 12px; color: #999; margin-top: 4px;">
              支持 JPG、PNG、BMP，单张不超过 5 MB
            </div>
          </div>
        </el-upload>
        <div v-if="form.paperFiles.length" style="width: 100%">
          <div v-for="(file, index) in form.paperFiles" :key="file.uid">
            <span>第 {{ index + 1 }} 页 · {{ file.name }}</span>
            <el-button link :disabled="uploading" @click="previewPaperPage(file.raw)">预览</el-button>
            <el-button link :disabled="uploading || index === 0" @click="movePaperPage(index, -1)">上移</el-button>
            <el-button link :disabled="uploading || index === form.paperFiles.length - 1"
              @click="movePaperPage(index, 1)">下移</el-button>
          </div>
        </div>
        <div v-if="form.paperFiles.length" style="margin-top: 8px; font-size: 13px; color: #67c23a;">
          已选择 {{ form.paperFiles.length }} 张试卷图片
        </div>
      </el-form-item>

      <!-- ====== 答题卡图片（可选） ====== -->
      <el-form-item label="答题卡图片">
        <DocumentScanner :disabled="uploading" :capacity="Infinity" @scanned="form.answerFiles.push(uploadScan($event))" />
        <el-upload
            v-model:file-list="form.answerFiles"
            :auto-upload="false"
            multiple
            drag
            accept=".jpg,.jpeg,.png,.bmp"
            :on-remove="() => {}"
        >
          <div style="padding: 30px 0">
            <el-icon :size="40" color="#67c23a"><UploadFilled /></el-icon>
            <div style="margin-top: 12px; color: #606266;">
              拖拽或点击上传答题卡图片（选填，支持多张）
            </div>
            <div style="font-size: 12px; color: #999; margin-top: 4px;">
              支持 JPG、PNG、BMP，单张不超过 5 MB
            </div>
          </div>
        </el-upload>
        <div v-if="form.answerFiles.length" style="margin-top: 8px; font-size: 13px; color: #67c23a;">
          已选择 {{ form.answerFiles.length }} 张答题卡图片
        </div>
        <div style="font-size: 12px; color: #999; margin-top: 4px;">
          💡 答题卡可选，若无独立答题卡可不上传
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
  <el-dialog v-if="paperPreview" :model-value="true" title="试卷页预览" width="min(700px, 94vw)"
    append-to-body @update:model-value="closePaperPreview">
    <img :src="paperPreview" alt="试卷页预览" style="display: block; max-width: 100%; margin: auto" />
  </el-dialog>
</template>
