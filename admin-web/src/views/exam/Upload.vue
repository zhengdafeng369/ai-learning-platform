<script setup lang="ts">
import PracticeOriginalImages from './PracticeOriginalImages.vue'
import AppPagination from '@/components/AppPagination.vue'
import { practiceFailure } from './practiceFailure'
import PracticeSubjectSelect from '@/components/PracticeSubjectSelect.vue'
import UploadFormDialog from './UploadFormDialog.vue'
import { usePracticeUpload } from './usePracticeUpload'
import { Plus } from '@element-plus/icons-vue'

const {
  router, route, needsFeaturePurchase, canUpload, returnToRecords, subjectLabels, statusMap,
  loading, recordList, total, originalPracticeId, pageNum, pageSize,
  searchStage, uploadStage, searchForm, handleSearch, handleReset, fetchList,
  retrying, retryPractice, uploadVisible, uploading, uploadStatus, uploadForm, draftBusy, accountId,
  storeDraft, restoreDraft, clearDraft, checking, issues, imageErrors, tooLarge, canSubmit,
  handleUpload, handleViewResult, handleDelete
} = usePracticeUpload()
</script>

<template>
  <div class="upload-container">
    <h2>试卷管理</h2>
    <el-button v-if="route.query.from === 'TeacherQuestionBank'" @click="router.push({ name: 'TeacherQuestionBank' })">返回收藏题库</el-button>
    <el-button v-if="route.query.from === 'ExamRecord'" @click="returnToRecords">返回批改记录</el-button>

    <!-- 搜索栏 -->
    <el-card class="search-card" shadow="never">
      <el-form :model="searchForm" inline>
        <el-form-item label="试卷名称">
          <el-input v-model="searchForm.title" placeholder="请输入" clearable style="width:180px" />
        </el-form-item>
        <el-form-item label="学段与科目">
          <PracticeSubjectSelect v-model="searchForm.subject" v-model:stage="searchStage" filter />
          <span>仅筛选历史记录</span>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 列表 -->
    <el-card>
      <div class="table-header">
        <span class="table-title">练习列表</span>
        <el-button v-if="canUpload" type="primary" @click="uploadVisible = true">
          <el-icon><Plus /></el-icon> 上传试卷
        </el-button>
      </div>

      <el-table :data="recordList" v-loading="loading" border stripe>
        <el-table-column prop="title" label="试卷名称" min-width="200" />
        <el-table-column prop="studentCode" label="学生编码" width="120" />
        <el-table-column prop="subject" label="学段与科目" width="100">
          <template #default="{ row }">{{ subjectLabels[row.subject] || row.subject }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 2 && row.errorMsg?.startsWith('部分完成，') ? 'warning' : statusMap[row.status]?.type || 'info'" size="small">
              {{ row.status === 2 && row.errorMsg?.startsWith('部分完成，') ? '部分完成' : statusMap[row.status]?.text || '未知' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="recordList.some(row => row.status === 3 || row.errorMsg)" label="失败原因与处理" min-width="235">
          <template #default="{ row }">
            <div v-if="row.status === 3 || row.errorMsg">
              {{ row.status === 2 ? row.errorMsg : practiceFailure(row.errorMsg) }}
              <div v-if="row.status === 3"><small>查询编号 {{ row.id }}</small></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="上传时间" width="160" />
        <el-table-column label="操作" width="310" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="originalPracticeId = String(row.id)">查看图片</el-button>
            <el-button
                type="success"
                size="small"
                link
                :disabled="row.status !== 2"
                @click="handleViewResult(row.id)"
            >
              查看结果
            </el-button>

            <el-button v-if="row.status === 3 && row.manageable && !row.similarWritten" type="warning"
              size="small" link :loading="retrying === row.id" @click="retryPractice(row)">重新批改</el-button>
            <el-button
                type="danger"
                size="small"
                link
                :disabled="row.status === 1"
                @click="handleDelete(row)"
            >
              删除
            </el-button>


          </template>
        </el-table-column>
      </el-table>

      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          @current-change="fetchList()"
          @size-change="fetchList()"
      />
    </el-card>

    <!-- ========== 上传弹窗 ========== -->
    <UploadFormDialog v-model="uploadVisible" v-model:stage="uploadStage" :form="uploadForm"
      :uploading="uploading" :upload-status="uploadStatus" :draft-busy="draftBusy"
      :needs-feature-purchase="needsFeaturePurchase" :can-submit="canSubmit" :account-id="accountId()"
      :checking="checking" :issues="issues" :image-errors="imageErrors" :too-large="tooLarge"
      @submit="handleUpload" @store-draft="storeDraft" @restore-draft="restoreDraft" @clear-draft="clearDraft" />
    <PracticeOriginalImages v-model="originalPracticeId" />
  </div>
</template>

<style scoped lang="scss" src="./Upload.scss"></style>
