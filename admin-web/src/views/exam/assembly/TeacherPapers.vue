<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { paperClasses, paperSubmissions, publishPaper, teacherPapers, type ClassPaper, type Submission } from '@/api/classPapers'

const emit = defineEmits<{ open: [id: string]; published: [id: string] }>()
const visible = ref(false)
const list = ref<ClassPaper[]>([])
const classes = ref<{ id: string; name: string }[]>([])
const busy = ref(false)
const error = ref('')
const selected = ref<ClassPaper>()
const classId = ref('')
const roster = ref<Submission[]>()
const submitted = computed(() => roster.value?.filter(student => student.submittedAt).length ?? 0)
const claimed = computed(() => roster.value?.filter(student => student.claimedAt).length ?? 0)

async function perform(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '操作失败，请重试' }
  finally { busy.value = false }
}
async function open() {
  selected.value = undefined
  roster.value = undefined
  visible.value = true
  await perform(async () => { list.value = (await teacherPapers()).data })
}
async function beginPublish(paper: ClassPaper) {
  selected.value = paper
  classId.value = ''
  roster.value = undefined
  classes.value = []
  await perform(async () => { classes.value = (await paperClasses()).data })
}
async function publish() {
  const id = selected.value?.id
  if (!id || !classId.value) return
  await perform(async () => {
    await publishPaper(id, classId.value)
    emit('published', id)
    selected.value = undefined
    ElMessage.success('试卷已发布，班级学生可下载并交卷')
    list.value = (await teacherPapers()).data
    // 发布完直接展示名单，教师不用再找一次入口确认学生是否已认领。
    const published = list.value.find(item => item.id === id)
    if (published) await showRoster(published)
  })
}
async function showRoster(paper: ClassPaper) {
  selected.value = paper
  roster.value = []
  await perform(async () => { roster.value = (await paperSubmissions(paper.id)).data })
}
defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" title="我的班级试卷" width="min(740px, 96vw)">
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <div v-loading="busy">
      <el-table :data="list" empty-text="暂无保存的试卷">
        <el-table-column prop="title" label="试卷名称" min-width="160" />
        <el-table-column label="状态" min-width="120">
          <template #default="{ row }">{{ row.dueAt ? '已分配练习' : row.publishedAt ? `已发布 · ${row.className || '原班级'}` : '草稿' }}</template>
        </el-table-column>
        <el-table-column label="操作" min-width="180">
          <template #default="{ row }">
            <el-button v-if="row.publishedAt" link type="primary" @click="showRoster(row)">查看交卷名单</el-button>
            <template v-else>
              <el-button link type="primary" @click="visible = false; emit('open', row.id)">继续编辑</el-button>
              <el-button link type="primary" @click="beginPublish(row)">发布到班级</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <section v-if="selected && !selected.publishedAt">
        <h3>发布「{{ selected.title }}」</h3>
        <el-select v-model="classId" placeholder="选择任教班级" no-data-text="暂无任教班级" style="max-width: 100%; width: 280px">
          <el-option v-for="item in classes" :key="item.id" :value="item.id" :label="item.name" />
        </el-select>
        <p>发布后学生可下载题卷，试卷内容和交卷名单将固定。</p>
        <el-button type="primary" :disabled="!classId || busy" @click="publish">确认发布</el-button>
      </section>
      <section v-if="selected?.publishedAt && roster">
        <h3>{{ selected.title }} · 交卷名单</h3>
        <p>已认领 {{ claimed }} 人（已认领未交 {{ claimed - submitted }} 人），未认领 {{ roster.length - claimed }} 人，已交 {{ submitted }} 人，共 {{ roster.length }} 人。</p>
        <el-table :data="roster">
          <el-table-column prop="name" label="学生" min-width="110" />
          <el-table-column label="认领状态" width="90">
            <template #default="{ row }">{{ row.claimedAt ? '已认领' : '未认领' }}</template>
          </el-table-column>
          <el-table-column label="交卷状态" width="90">
            <template #default="{ row }">{{ row.submittedAt ? '已交' : '未交' }}</template>
          </el-table-column>
          <el-table-column label="认领时间" min-width="145">
            <template #default="{ row }">{{ row.claimedAt || '—' }}</template>
          </el-table-column>
          <el-table-column label="交卷时间" min-width="145">
            <template #default="{ row }">{{ row.submittedAt || '—' }}</template>
          </el-table-column>
        </el-table>
        <p class="roster-hint">学生需先在「班级试卷与练习」中点「认领并打印」，才会出现提交入口。</p>
      </section>
    </div>
  </el-dialog>
</template>
