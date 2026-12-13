<script setup lang="ts">
import { practiceSubjects } from '@/api/practiceSubjects'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import curriculum from './curriculum.json'
import Blueprint from './Blueprint.vue'
import TeacherPapers from './TeacherPapers.vue'
import { paperDraft, savePaperDraft, type BlueprintDraft } from '@/api/classPapers'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'

const subject = ref('JHighSchool_Math')
const topicText = ref('')
const mathCatalog = computed(() => subject.value === 'JHighSchool_Math')
const manualPoints = computed(() => [...new Set(topicText.value.split(/[\n；;]+/).map(value => value.trim()).filter(Boolean))]
  .filter(value => value.length <= 200).slice(0, 100).map(title => ({
    id: title, title, path: practiceSubjects[subject.value as keyof typeof practiceSubjects], pending: false
  })))
const books = curriculum.map(({ chapters, ...book }) => book)
const chapters = curriculum.flatMap(book => book.chapters.map(({ sections, ...chapter }) =>
  ({ ...chapter, bookId: book.id })))
const sections = curriculum.flatMap(book => book.chapters.flatMap(chapter =>
  chapter.sections.map(({ points, ...section }) => ({ ...section, chapterId: chapter.id }))))
const points = curriculum.flatMap(book => book.chapters.flatMap(chapter =>
  chapter.sections.flatMap(section => section.points.map(point => ({
    ...point, sectionId: section.id, pending: point.note.includes('待核')
  })))))
type Point = typeof points[number]

const draft = ref(points.map(point => ({ ...point })))
const checked = ref(new Set<string>())
const grade = ref('八年级')
const term = ref('上学期')
const search = ref('')
const onlyPending = ref(false)
const preview = ref(false)
const blueprint = ref(false)
const edit = ref<{ id: string; bookId: string; chapterId: string; sectionId: string; pending: boolean }>()
const book = computed(() => books.find(item => item.grade === grade.value && item.term === term.value)!)
const grades = [...new Set(books.map(item => item.grade))]
const bookMap = new Map(books.map(item => [item.id, item] as const))
const chapterMap = new Map(chapters.map(item => [item.id, item] as const))
const sectionMap = new Map(sections.map(item => [item.id, item] as const))
const pointsBySection = computed(() => {
  const lookup = new Map<string, Point[]>()
  for (const point of draft.value) {
    const group = lookup.get(point.sectionId) ?? []
    group.push(point)
    lookup.set(point.sectionId, group)
  }
  return lookup
})
const bookChapters = computed(() => chapters.filter(chapter => chapter.bookId === book.value.id))
const visibleChapters = computed(() => {
  const query = search.value.trim().toLowerCase()
  return bookChapters.value.map(chapter => {
    const chapterSections = sections.filter(section => section.chapterId === chapter.id)
    const groups = chapterSections.map(section => {
      const allPoints = pointsBySection.value.get(section.id) ?? []
      const visiblePoints = allPoints.filter(point => {
        const matches = !query || [chapter.title, section.title, point.title, point.note]
          .some(value => value.toLowerCase().includes(query))
        return matches && (!onlyPending.value || pending(point))
      })
      return { ...section, points: visiblePoints, allPoints }
    })
    return {
      ...chapter,
      groups: groups.filter(group => group.points.length || (!query && !onlyPending.value)),
      allPoints: groups.flatMap(group => group.allPoints)
    }
  }).filter(chapter => chapter.groups.length)
})
const selected = computed(() => draft.value.filter(point => checked.value.has(point.id)))
const blueprintPoints = computed(() => !mathCatalog.value ? manualPoints.value : selected.value.map(point => ({
  id: point.id, title: point.title, path: path(point), pending: pending(point)
})))
const currentCount = computed(() => visibleChapters.value.flatMap(c => c.groups).flatMap(s => s.points).length)
const editedCount = computed(() => draft.value.filter((point, index) =>
  point.sectionId !== points[index]?.sectionId || point.pending !== points[index]?.pending).length)
const editChapters = computed(() => chapters.filter(chapter => chapter.bookId === edit.value?.bookId))
const editSections = computed(() => sections.filter(section => section.chapterId === edit.value?.chapterId))
const editPoint = computed(() => draft.value.find(point => point.id === edit.value?.id))

function pending(point: Point) {
  return point.pending || placement(point).book.note !== '' || placement(point).section.title.includes('待核')
}
function placement(point: Point) {
  const section = sectionMap.get(point.sectionId)!
  const chapter = chapterMap.get(section.chapterId)!
  return { section, chapter, book: bookMap.get(chapter.bookId)! }
}
function path(point: Point) {
  const where = placement(point)
  return [where.book.grade + where.book.term, where.chapter.title, where.section.title].join(' / ')
}
function checkState(items: Point[]) {
  const count = items.filter(point => checked.value.has(point.id)).length
  return { all: items.length > 0 && count === items.length, partial: count > 0 && count < items.length }
}
function setChecked(items: Point[], value: boolean) {
  const next = new Set(checked.value)
  for (const point of items) {
    if (value) next.add(point.id)
    else next.delete(point.id)
  }
  checked.value = next
}
function changeChecked(items: Point[], event: Event) {
  setChecked(items, (event.target as HTMLInputElement).checked)
}
function editPlacement(point: Point) {
  const where = placement(point)
  edit.value = { id: point.id, bookId: where.book.id, chapterId: where.chapter.id,
    sectionId: where.section.id, pending: point.pending }
}
function changeEditBook() {
  if (!edit.value) return
  edit.value.chapterId = editChapters.value[0]?.id ?? ''
  changeEditChapter()
}
function changeEditChapter() {
  if (edit.value) edit.value.sectionId = editSections.value[0]?.id ?? ''
}
function applyEdit() {
  if (!edit.value || !editPoint.value || !sectionMap.has(edit.value.sectionId)) return
  editPoint.value.sectionId = edit.value.sectionId
  editPoint.value.pending = edit.value.pending
  edit.value = undefined
  ElMessage.success('已更新页面草稿')
}

interface EditorDraft {
  points: Point[]
  checked: string[]
  grade: string
  term: string
  subject?: string
  topicText?: string
  blueprint?: BlueprintDraft
}
const permissions = usePermissionStore()
const user = useUserStore()
const canSave = computed(() => (user.userInfo?.role || user.userInfo?.userType) === 'TEACHER'
  && !permissions.effective.readOnlyPages.includes('/exam/assembly'))
const currentId = ref<string | null>(null)
const paperTitle = ref('')
const editor = ref<InstanceType<typeof Blueprint>>()
const manager = ref<InstanceType<typeof TeacherPapers>>()
const savedBlueprint = ref<BlueprintDraft>()
const editorVersion = ref(0)
const saving = ref(false)
async function saveDraft() {
  if (saving.value) return
  if (!paperTitle.value.trim()) { ElMessage.warning('请先填写试卷名称'); return }
  saving.value = true
  try {
    const state: EditorDraft = { points: draft.value, checked: [...checked.value], grade: grade.value, term: term.value,
      subject: subject.value, topicText: topicText.value, blueprint: editor.value?.snapshot() ?? savedBlueprint.value }
    currentId.value = (await savePaperDraft(currentId.value, paperTitle.value.trim(), state)).data
    ElMessage.success('试卷草稿已保存')
  } catch (cause) { ElMessage.error(cause instanceof Error ? cause.message : '草稿保存失败') }
  finally { saving.value = false }
}
async function openDraft(id: string) {
  if (saving.value) return
  saving.value = true
  try {
    const { data } = await paperDraft<EditorDraft>(id)
    const state = data.state
    if (!Array.isArray(state.points) || !Array.isArray(state.checked)) throw new Error('草稿格式无法读取')
    currentId.value = id
    paperTitle.value = data.title
    subject.value = state.subject ?? "JHighSchool_Math"
    topicText.value = state.topicText ?? ""
    draft.value = state.points
    checked.value = new Set(state.checked)
    grade.value = state.grade
    term.value = state.term
    savedBlueprint.value = state.blueprint
    editorVersion.value++
    blueprint.value = Boolean(state.blueprint)
  } catch (cause) { ElMessage.error(cause instanceof Error ? cause.message : '草稿打开失败') }
  finally { saving.value = false }
}
function changeSubject() {
  blueprint.value = false
  savedBlueprint.value = undefined
  editorVersion.value++
  currentId.value = null
  topicText.value = ''
}
function newDraft() {
  currentId.value = null
  paperTitle.value = ''
  draft.value = points.map(point => ({ ...point }))
  checked.value = new Set()
  savedBlueprint.value = undefined
  editorVersion.value++
}
</script>

<template>
  <div class="assembly role-workspace">
    <WorkspacePageHeader title="智能组卷" description="从教材知识点选定范围，设置组卷蓝图并预览试卷。">
      <template v-if="(user.userInfo?.role || user.userInfo?.userType) === 'TEACHER'">
        <el-button v-if="!permissions.effective.hiddenPages.includes('/exam/question-bank')"
          @click="$router.push({ name: 'TeacherQuestionBank' })">我的收藏题库</el-button>
        <el-button v-if="canSave" @click="manager?.open()">我的试卷</el-button>
      </template>
    </WorkspacePageHeader>

    <el-card v-if="canSave" class="assembly-draft" shadow="never">
      <el-space wrap>
        <el-input v-model="paperTitle" maxlength="120" aria-label="试卷名称" placeholder="输入试卷名称" />
        <el-button type="primary" :loading="saving" @click="saveDraft">保存草稿</el-button>
        <el-button v-if="currentId" :disabled="saving" @click="newDraft">新建草稿</el-button>
      </el-space>
    </el-card>
    <TeacherPapers v-if="canSave" ref="manager" @open="openDraft"
      @published="id => { if (currentId === id) currentId = null }" />
    <section class="assembly-guide" aria-labelledby="assembly-guide-title">
      <h2 id="assembly-guide-title">如何生成试卷</h2>
      <ol>
        <li>选择学科，再勾选或填写考点，点击「设置组卷蓝图」。</li>
        <li>设置题型、题量、分值和难度比例，点击「生成蓝图预览」。在蓝图里核对每题的主考点，需要综合考查时可添加关联考点。</li>
        <li>核对后点击「生成试卷预览」。按钮旁会显示生成进度和结果。</li>
      </ol>
      <p><strong>生成完成</strong>表示全部题位已有题目，点击「查看试卷结果」即可查看。</p>
      <p><strong>有题待补或未能生成题目</strong>时，可在结果里查看待补原因，调整考点或难度后再试。若提示<strong>生成失败</strong>，点击「重试生成试卷预览」。</p>
    </section>

    <el-card class="assembly-draft" shadow="never">
      <el-form-item label="组卷学科">
        <el-select v-model="subject" aria-label="组卷学科" style="width: 180px" @change="changeSubject">
          <el-option v-for="(label, code) in practiceSubjects" :key="code" :value="code" :label="label" />
        </el-select>
      </el-form-item>
      <template v-if="!mathCatalog">
        <el-input v-model="topicText" type="textarea" :rows="4" maxlength="4000"
          placeholder="每行输入一个考点，例如：物质的量与摩尔质量" aria-label="本卷考点" />
        <el-button type="primary" :disabled="!manualPoints.length" @click="blueprint = true">设置组卷蓝图</el-button>
      </template>
    </el-card>
    <div v-if="mathCatalog" class="workspace">
      <section class="panel catalog" aria-labelledby="catalog-title">
        <div class="panel-heading">
          <div>
            <h2 id="catalog-title">教材知识点</h2>
            <p>人教版初中数学</p>
          </div>
          <span class="count">{{ currentCount }} 个知识点</span>
        </div>

        <div class="filters">
          <label>年级
            <select v-model="grade" aria-label="年级">
              <option v-for="item in grades" :key="item" :value="item">{{ item }}</option>
            </select>
          </label>
          <div>
            <label>学期</label>
            <el-radio-group v-model="term" aria-label="学期">
              <el-radio-button value="上学期">上学期</el-radio-button>
              <el-radio-button value="下学期">下学期</el-radio-button>
            </el-radio-group>
          </div>
          <label class="search">搜索
            <input v-model="search" type="search" placeholder="输入章、节或知识点名称" />
          </label>
          <label class="pending-filter"><input v-model="onlyPending" type="checkbox" /> 仅看待核</label>
        </div>
        <p v-if="book.note" class="volume-note">本册新版目录待核，仍可勾选供预览。</p>

        <div v-if="visibleChapters.length" class="tree"
          :key="`${book.id}:${Boolean(search.trim())}:${onlyPending}`">
          <details v-for="(chapter, index) in visibleChapters" :key="chapter.id"
            :open="index === 0 || Boolean(search.trim()) || onlyPending">
            <summary>
              <input type="checkbox" :aria-label="`勾选整章 ${chapter.title}`"
                :disabled="!chapter.allPoints.length" :checked="checkState(chapter.allPoints).all"
                :indeterminate.prop="checkState(chapter.allPoints).partial"
                @click.stop @change="changeChecked(chapter.allPoints, $event)" />
              <strong>{{ chapter.title }}</strong>
              <span class="chapter-count">{{ chapter.allPoints.length }} 项</span>
            </summary>

            <div v-for="section in chapter.groups" :key="section.id" class="section">
              <div class="section-heading">
                <label>
                  <input type="checkbox" :disabled="!section.allPoints.length" :checked="checkState(section.allPoints).all"
                    :indeterminate.prop="checkState(section.allPoints).partial" @change="changeChecked(section.allPoints, $event)" />
                  {{ section.title }}
                </label>
              </div>
              <p v-if="!section.points.length" class="empty-section">本节暂无知识点</p>
              <div v-for="point in section.points" :key="point.id" class="point">
                <label>
                  <input type="checkbox" :checked="checked.has(point.id)" @change="changeChecked([point], $event)" />
                  <span>{{ point.title }}</span>
                </label>
                <span v-if="pending(point)" class="status" :title="point.note || '教材位置待核'">待核</span>
                <el-button link type="primary" :aria-label="`校订 ${point.title}`" @click="editPlacement(point)">校订</el-button>
              </div>
            </div>
          </details>
        </div>
        <el-empty v-else description="没有符合筛选条件的知识点" :image-size="72" />
        <p v-if="search.trim() || onlyPending" class="filter-note">勾选章或节时，会包含该范围内被筛选隐藏的知识点。</p>
      </section>

      <aside class="panel selection" aria-labelledby="selection-title">
        <h2 id="selection-title">已选范围 <span class="count">{{ selected.length }}</span></h2>
        <p v-if="!selected.length">从目录勾选知识点。切换年级或学期时，已选项会保留。</p>
        <ul v-else class="selected-list">
          <li v-for="point in selected" :key="point.id">
            <div>
              <strong>{{ point.title }}</strong>
              <small>{{ path(point) }}</small>
            </div>
            <el-button link :aria-label="`移除 ${point.title}`" @click="setChecked([point], false)">移除</el-button>
          </li>
        </ul>
        <div class="selection-actions">
          <el-button type="primary" :disabled="!selected.length" @click="blueprint = true">设置组卷蓝图</el-button>
          <el-button link :disabled="!selected.length" @click="preview = true">预览组卷范围</el-button>
          <el-button link :disabled="!selected.length" @click="checked = new Set()">清空</el-button>
        </div>
        <p v-if="editedCount" class="edited">已校订 {{ editedCount }} 项</p>
      </aside>
    </div>

    <el-dialog :model-value="Boolean(edit)" title="校订知识点" width="min(520px, 94vw)"
      @update:model-value="(value: boolean) => { if (!value) edit = undefined }">
      <div v-if="edit && editPoint" class="edit-fields">
        <strong>{{ editPoint.title }}</strong>
        <p v-if="editPoint.note">原稿备注：{{ editPoint.note }}</p>
        <label>年级与学期
          <select v-model="edit.bookId" @change="changeEditBook">
            <option v-for="item in books" :key="item.id" :value="item.id">{{ item.grade }} · {{ item.term }}</option>
          </select>
        </label>
        <label>归属章节
          <select v-model="edit.chapterId" @change="changeEditChapter">
            <option v-for="item in editChapters" :key="item.id" :value="item.id">{{ item.title }}</option>
          </select>
        </label>
        <label>归属小节
          <select v-model="edit.sectionId">
            <option v-for="item in editSections" :key="item.id" :value="item.id">{{ item.title }}</option>
          </select>
        </label>
        <label class="pending-filter"><input v-model="edit.pending" type="checkbox" /> 标记此知识点待核</label>
        <p v-if="bookMap.get(edit.bookId)?.note || sectionMap.get(edit.sectionId)?.title.includes('待核')">
          目标教材位置仍待核。
        </p>
      </div>
      <template #footer>
        <el-button @click="edit = undefined">取消</el-button>
        <el-button type="primary" @click="applyEdit">应用到草稿</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="blueprint" title="组卷蓝图" width="min(980px, 96vw)">
      <Blueprint :key="editorVersion" ref="editor" :points="blueprintPoints" :subject="subject" :initial="savedBlueprint" />
      <template #footer>
        <el-space wrap>
          <el-input v-if="canSave" v-model="paperTitle" maxlength="120" aria-label="试卷名称" placeholder="输入试卷名称" />
          <el-button v-if="canSave" type="primary" :loading="saving" @click="saveDraft">保存草稿</el-button>
          <el-button @click="blueprint = false">返回选点</el-button>
        </el-space>
      </template>
    </el-dialog>

    <el-dialog v-model="preview" title="组卷范围预览" width="min(680px, 94vw)">
      <p>共 {{ selected.length }} 个知识点，其中 {{ selected.filter(pending).length }} 个待核。</p>
      <ul class="preview-list">
        <li v-for="point in selected" :key="point.id">
          <strong>{{ point.title }}</strong> <span v-if="pending(point)" class="status">待核</span>
          <small>{{ path(point) }}</small>
        </li>
      </ul>
      <template #footer><el-button type="primary" @click="preview = false">返回选点</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.assembly-guide {
  padding: 16px 20px;
  border: 1px solid #d7e6d9;
  border-radius: 14px;
  background: #eef5ef;
  line-height: 1.65;
}
.assembly :deep(.workspace-page-header .el-button + .el-button) { margin-left: 0; }
.assembly-guide h2 { margin: 0 0 8px; font-size: 16px; }
.assembly-guide ol { margin: 0 0 8px; padding-inline-start: 1.5em; }
.assembly-guide p { margin: 4px 0 0; }
h2 { margin: 0; font-size: 17px; }
p { margin: 8px 0 0; color: var(--el-text-color-secondary); line-height: 1.55; }
.workspace { display: grid; grid-template-columns: minmax(0, 1fr) minmax(260px, .46fr); gap: 20px; align-items: start; }
.panel { border: 1px solid #e0e8e1; border-radius: 14px; padding: 20px; background: #fff; min-width: 0; }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.count { color: #165752; background: #e6f2ef; border-radius: 16px; padding: 4px 9px; font-size: 12px; white-space: nowrap; }
.filters { display: flex; align-items: end; flex-wrap: wrap; gap: 10px; padding: 16px 0; }
.filters > label, .edit-fields > label { display: grid; gap: 6px; font-size: 13px; }
.filters .search { flex: 1 1 170px; min-width: 0; }
select, input[type="search"] { box-sizing: border-box; max-width: 100%; width: 100%; border: 1px solid #b9cad6; padding: 7px 9px; color: inherit; background: #fff; border-radius: 6px; min-height: 34px; }
input[type="checkbox"] { accent-color: var(--el-color-primary); flex: none; margin: 0; width: 16px; height: 16px; }
.filters .pending-filter, .edit-fields .pending-filter { display: flex; align-items: center; gap: 7px; min-height: 34px; }
.volume-note, .filter-note { margin: 0 0 10px; font-size: 13px; }
.filter-note { margin: 10px 0 0; }
.tree { border-block: 1px solid #e3ebe5; }
details + details { border-top: 1px solid #e3ebe5; }
summary { display: flex; gap: 10px; align-items: center; padding: 12px 7px; cursor: pointer; list-style: none; }
summary::-webkit-details-marker { display: none; }
summary::before { content: '›'; color: #4d6a82; font-size: 21px; line-height: 1; }
details[open] > summary::before { transform: rotate(90deg); }
.chapter-count { margin-left: auto; white-space: nowrap; font-size: 12px; color: #51687a; }
.section { padding: 0 0 10px 15px; }
.section-heading { padding: 8px; background: #eef5ef; border-radius: 6px; font-size: 14px; }
.section-heading label, .point label { display: flex; align-items: center; gap: 8px; min-width: 0; cursor: pointer; }
.point { display: flex; align-items: center; gap: 8px; min-height: 40px; padding: 0 5px 0 8px; border-bottom: 1px solid #eef2f5; font-size: 14px; }
.point label { flex: 1; padding: 5px 0; overflow-wrap: anywhere; }
.status { background: #fff2d9; color: #87510c; border-radius: 4px; padding: 2px 5px; font-size: 12px; white-space: nowrap; }
.empty-section { margin-left: 8px; font-size: 13px; }
.selected-list, .preview-list { padding: 0; list-style: none; margin: 12px 0; max-height: 48vh; overflow: auto; }
.selected-list li { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
.selected-list li, .preview-list li { padding: 9px 0; border-bottom: 1px solid #e3ebe5; overflow-wrap: anywhere; }
small { display: block; margin-top: 3px; color: var(--el-text-color-secondary); }
.selection-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 14px; }
.selection-actions :deep(.el-button + .el-button) { margin-left: 0; }
.edited { font-size: 13px; }
.edit-fields { display: grid; gap: 12px; }
@media (max-width: 850px) { .workspace { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 470px) { .panel { padding: 13px; } .section { padding-left: 4px; } .point { gap: 5px; } }
</style>
