<template>
  <div class="upload-container">
    <el-card>
      <template #header>新建练习</template>
      <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-width="150px"
          label-position="right"
      >
        <el-form-item label="练习标题（必填）" prop="title">
          <el-input v-model="form.title" placeholder="如：高一数学期末模拟" />
        </el-form-item>
        <el-form-item label="考试时间" prop="examTime">
          <ExamTimeInput v-model="form.examTime" :disabled="uploading" />
        </el-form-item>
        <el-form-item label="学段与科目（必填）" prop="subject">
          <PracticeSubjectSelect v-model="form.subject" v-model:stage="schoolStage" />
        </el-form-item>
        <el-form-item label="试卷图片（必填）" prop="paperFiles">
          <el-upload
              v-model:file-list="paperFileList"
              multiple
              :auto-upload="false"
              :disabled="uploading"
              list-type="picture-card"
          >
            <el-icon><Plus /></el-icon>
            <template #tip>
              <div class="el-upload__tip">支持 jpg/png 格式，必须至少上传一张</div>
            </template>
          </el-upload>
        </el-form-item>

        <el-form-item label="答题卡图片（可选）">
          <el-upload
              v-model:file-list="answerFileList"
              multiple
              :auto-upload="false"
              :disabled="uploading"
              list-type="picture-card"
          >
            <el-icon><Plus /></el-icon>
            <template #tip>
              <div class="el-upload__tip">支持 jpg/png 格式（可选）</div>
            </template>
          </el-upload>
        </el-form-item>

        <UploadImageFeedback :checking="checking" :issues="issues" :errors="errors" :too-large="tooLarge" />
        <el-form-item>
          <el-button type="primary" :disabled="!canSubmit" :loading="uploading" @click="submitPractice">
            图片上传
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup>
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import { ref, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import UploadImageFeedback from '@/views/exam/UploadImageFeedback.vue'
import { confirmImageWarnings, useUploadImageChecks } from '@/views/exam/useUploadImageChecks'
import { uploadPractice } from '@/api/practice'
import PracticeSubjectSelect from '@/components/PracticeSubjectSelect.vue'

const schoolStage = ref('')

const formRef = ref(null)
const form = reactive({
  examTime: '',
  title: '',
  subject: ''
})
const paperFileList = ref([])
const answerFileList = ref([])
const uploading = ref(false)
const { checking, issues, errors, tooLarge, canSubmit } = useUploadImageChecks(
  () => [...paperFileList.value, ...answerFileList.value].map(file => file.raw),
)

// 自定义校验：试卷图片至少一张
const validatePaperFiles = (rule, value, callback) => {
  if (paperFileList.value.length === 0) {
    callback(new Error('请至少上传一张试卷图片'))
  } else {
    callback()
  }
}

// 表单校验规则
const rules = {
  examTime: [{ required: true, message: '请选择考试时间', trigger: 'change' }],
  title: [{ required: true, message: '请输入练习标题', trigger: 'blur' }],
  subject: [{ required: true, message: '请选择学科', trigger: 'change' }],
  paperFiles: [{ validator: validatePaperFiles, trigger: 'change' }]
}


const submitPractice = async () => {
  if (!formRef.value) return
  await formRef.value.validate()
  if (paperFileList.value.length === 0) {
    ElMessage.warning('请至少上传一张试卷图片')
    return
  }

  const formData = new FormData()
  formData.append('title', form.title)
  formData.append('subject', form.subject)
  formData.append('examTime', form.examTime)

  for (const file of paperFileList.value) {
    formData.append('paperFiles', file.raw)
  }
  for (const file of answerFileList.value) {
    formData.append('answerFiles', file.raw)
  }

  if (uploading.value || !canSubmit.value) return
  uploading.value = true
  try {
    if (!await confirmImageWarnings(issues.value) || !canSubmit.value) return
    const res = await uploadPractice(formData)

    ElMessage.success('上传成功，正在识别批改')
    // 跳转到结果页
    // router.push(`/practice/result/${res.data}`)
  } catch (error) {
    console.error(error)
    ElMessage.error('上传失败，请重试')
  } finally {
    uploading.value = false
  }
}
</script>

<style scoped>
.upload-container {
  padding: 20px;
}
</style>