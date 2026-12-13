<template>
  <div class="directory">
    <el-card>
      <template #header>
        <div class="toolbar">
          <h2>知识点目录</h2>
          <el-button type="primary" @click="openNew('0', $event)">新增根节点</el-button>
          <el-button @click="unassignedOpen = true">待归类（{{ snapshot.unassigned.length }}）</el-button>
          <el-button v-if="snapshot.nodes.length" type="danger" plain @click="remove()">清空当前学科目录</el-button>
        </div>
      </template>
      <div class="toolbar filters">
        <el-select v-model="grade" :disabled="loading || saving || dialog || unassignedOpen"
          aria-label="年级" clearable placeholder="全部年级" @change="syncSubjectForGrade" style="width: 160px">
          <el-option v-for="option in grades" :key="option" :value="option" :label="option" />
        </el-select>
        <el-select v-model="subject" :disabled="loading || saving || dialog || unassignedOpen"
          aria-label="学科" @change="load" style="width: 130px">
          <el-option v-for="option in availableSubjects" :key="option[0]" :value="option[0]" :label="option[1]" />
        </el-select>
        <el-input v-model="keyword" aria-label="目录名称" clearable placeholder="搜索目录名称" style="width: 220px" />
      </div>
      <el-table :data="visibleTree" row-key="id" :expand-row-keys="expandedKeys"
        @expand-change="rememberExpansion" v-loading="loading" empty-text="目录为空，可新增根节点">
        <el-table-column prop="name" label="节点名称" min-width="300" />
        <el-table-column prop="grade" label="年级" width="110" />
        <el-table-column prop="sortOrder" label="排序" width="80" />
        <el-table-column label="操作" width="274" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openNew(row.parentId, $event)">加同级</el-button>
            <el-button link type="primary" @click="openNew(row.id, $event)">加子级</el-button>
            <el-button link type="primary" @click="openEdit(row, $event)">编辑</el-button>
            <el-button link type="danger" @click="remove(row)">删除整枝</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-drawer v-model="unassignedOpen" title="待归类知识点" size="min(520px, 95vw)">
      <el-input v-model="unassignedSearch" aria-label="搜索待归类" placeholder="搜索待归类知识点" clearable />
      <el-empty v-if="!unassigned.length" description="没有待归类知识点" />
      <ul class="unassigned">
        <li v-for="point in unassigned" :key="point.id">
          {{ point.name }} <el-button type="primary" link @click="openNew('0', $event, point)">挂入目录</el-button>
        </li>
      </ul>
    </el-drawer>
    <el-dialog v-model="dialog" :title="form.id ? '编辑目录节点' : form.knowledgeId ? '挂入知识点' : '新增目录节点'"
      width="min(540px, 94vw)" @opened="nameInput?.focus()" @close-auto-focus="restoreFocus">
      <el-form label-width="95px" @submit.prevent="save">
        <el-form-item label="名称">
          <el-input ref="nameInput" v-model="form.name" maxlength="100" placeholder="请输入名称" :readonly="!!form.knowledgeId && !form.id" />
        </el-form-item>
        <el-form-item label="上级目录">
          <el-tree-select v-model="form.parentId" :data="parentOptions" node-key="id"
            :props="{ label: 'name', children: 'children' }" check-strictly filterable :render-after-expand="false"
            aria-label="上级目录" style="width: 100%" />
        </el-form-item>
        <el-form-item label="年级">
          <el-select v-model="form.grade" clearable placeholder="沿用上级年级" style="width: 100%">
            <el-option v-for="option in grades" :key="option" :value="option" :label="option" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="0" :precision="0" />
          <span class="order-hint">数字越小越靠前</span>
        </el-form-item>
        <el-form-item v-if="!form.id && !form.knowledgeId" label="节点类型">
          <el-checkbox v-model="form.createKnowledge">同时创建可关联试卷的知识点</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!form.name.trim()" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getTree, knowledgeDirectory, updateKnowledgeDirectory, type DirectoryEntry, type DirectoryNode,
  type DirectorySnapshot } from '@/api/knowledge'
import { practiceSubjectsForStage } from '@/api/practiceSubjects'
import { displayTree, normalizeGrade, type DisplayNode } from './curriculumTree'

interface TreeNode extends DirectoryNode { children: TreeNode[] }

const subjects = [['math', '数学'], ['chinese', '语文'], ['english', '英语'], ['politics', '政治'], ['history', '历史'], ['geography', '地理'], ['physics', '物理'], ['chemistry', '化学'], ['biology', '生物']] as const
const grades = ['一年级', '二年级', '三年级', '四年级', '五年级', '六年级', '七年级', '八年级', '九年级', '高一', '高二', '高三']
const subject = ref('math')
const grade = ref('')
const gradeSubjectExclusions: Record<string, readonly string[]> = {
  七年级: ['physics', 'chemistry'],
  八年级: ['chemistry'],
  九年级: ['biology', 'geography'],
}
const availableSubjects = computed(() => {
  if (!grade.value) return subjects
  const stage = grade.value.startsWith('高') ? 'SHighSchool'
    : gradeSubjectExclusions[grade.value] ? 'JHighSchool' : 'PrimarySchool'
  const supported = new Set(practiceSubjectsForStage(stage).map(([code]) => code.slice(stage.length + 1).toLowerCase()))
  const excluded = gradeSubjectExclusions[grade.value] ?? []
  return subjects.filter(([code]) => supported.has(code) && !excluded.includes(code))
})
const keyword = ref('')
const snapshot = ref<DirectorySnapshot>({ nodes: [], unassigned: [], initialized: false })
const loading = ref(false)
const saving = ref(false)
const dialog = ref(false)
const unassignedOpen = ref(false)
const unassignedSearch = ref('')
const nameInput = ref<{ focus: () => void }>()
let opener: HTMLElement | undefined
const expanded = ref(new Map<string, boolean>())
const newForm = () => ({ id: undefined as string | undefined, parentId: '0', name: '', grade: '', sortOrder: 0,
  knowledgeId: undefined as string | undefined, createKnowledge: false })
const form = reactive(newForm())

const tree = computed(() => {
  const byId = new Map(snapshot.value.nodes.map(node => [node.id, { ...node, children: [] } as TreeNode]))
  const roots: TreeNode[] = []
  for (const node of byId.values()) {
    const parent = byId.get(node.parentId)
    const siblings = parent?.children ?? roots
    siblings.push(node)
  }
  return roots
})

function filter(nodes: TreeNode[], parentMatches = false, inherited = ''): TreeNode[] {
  const search = keyword.value.trim().toLowerCase()
  return nodes.flatMap(node => {
    const effectiveGrade = normalizeGrade(node.grade) || inherited
    const nameMatches = parentMatches || node.name.toLowerCase().includes(search)
    const children = filter(node.children, nameMatches, effectiveGrade)
    return children.length || (nameMatches && (!grade.value || effectiveGrade === grade.value))
      ? [{ ...node, grade: effectiveGrade, children }] : []
  })
}

const visibleTree = computed(() => filter(tree.value))
const expandedKeys = computed(() => {
  const keys: string[] = []
  function collect(nodes: TreeNode[], depth: number) {
    for (const node of nodes) {
      if (node.children.length && (expanded.value.get(node.id) ?? (depth === 0 || !!keyword.value || !!grade.value))) keys.push(node.id)
      collect(node.children, depth + 1)
    }
  }
  collect(visibleTree.value, 0)
  return keys
})
function rememberExpansion(node: TreeNode, open: boolean) { expanded.value.set(node.id, open) }

const parentOptions = computed(() => {
  function allowed(nodes: TreeNode[]): TreeNode[] {
    return nodes.filter(node => node.id !== form.id).map(node => ({ ...node, children: allowed(node.children) }))
  }
  return [{ id: '0', name: '根级', children: allowed(tree.value) }]
})
const unassigned = computed(() => snapshot.value.unassigned.filter(node => node.name.toLowerCase().includes(unassignedSearch.value.trim().toLowerCase())))

function syncSubjectForGrade() {
  if (availableSubjects.value.some(([code]) => code === subject.value)) return
  const next = availableSubjects.value[0]
  if (!next) return
  subject.value = next[0]
  void load()
}

let request = 0
async function load() {
  const current = ++request
  const selected = subject.value
  loading.value = true
  expanded.value.clear()
  snapshot.value = { nodes: [], unassigned: [], initialized: false }
  try {
    let { data } = await knowledgeDirectory(selected)
    if (!data.initialized && selected === 'math' && request === current) {
      // 仅首次把既有教材分组转成真实目录，清空以后保留空目录。
      const legacy = (await getTree(selected)).data
      const available = new Set(data.unassigned.map(point => point.id))
      const toEntry = (node: DisplayNode, root = false): DirectoryEntry => ({
        name: node.name, grade: root ? node.grade : undefined, knowledgeId: node.group ? undefined : String(node.id),
        children: node.children.filter(child => child.group || available.has(String(child.id))).map(child => toEntry(child))
      })
      data = (await updateKnowledgeDirectory(selected, 'initialize', displayTree(legacy, selected, true).map(node => toEntry(node, true)))).data
    }
    if (request === current) snapshot.value = data
  } catch { /* 请求层显示加载错误 */ }
  finally { if (request === current) loading.value = false }
}

function openNew(parentId: string, event: MouseEvent, point?: DirectoryNode) {
  opener = event.currentTarget as HTMLElement
  const nextOrder = Math.max(-1, ...snapshot.value.nodes.filter(n => n.parentId === parentId).map(n => n.sortOrder)) + 1
  Object.assign(form, newForm(), { parentId, sortOrder: nextOrder, name: point?.name ?? '', knowledgeId: point?.knowledgeId })
  dialog.value = true
}
function openEdit(node: DirectoryNode, event: MouseEvent) {
  opener = event.currentTarget as HTMLElement
  Object.assign(form, newForm(), snapshot.value.nodes.find(item => item.id === node.id))
  dialog.value = true
}
function restoreFocus() { void nextTick(() => opener?.focus({ preventScroll: true })) }

async function save() {
  if (saving.value || !form.name.trim()) return
  saving.value = true
  try {
    const { data } = await updateKnowledgeDirectory(subject.value, 'save', { ...form, name: form.name.trim() })
    snapshot.value = data
    if (form.parentId !== '0') expanded.value.set(form.parentId, true)
    dialog.value = false
    ElMessage.success('已保存')
  } catch { /* 请求层显示保存错误 */ }
  finally { saving.value = false }
}

async function remove(node?: DirectoryNode) {
  const target = node ? `「${node.name}」及其子目录` : '当前学科的全部目录'
  try {
    await ElMessageBox.confirm(`删除${target}？其中已关联的知识点会回到待归类，试卷和错题的历史关联会保留。`,
      '确认删除目录', { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' })
    snapshot.value = (await updateKnowledgeDirectory(subject.value, 'delete', undefined, node?.id)).data
    ElMessage.success('已删除目录')
  } catch { /* 取消或请求层已显示失败 */ }
}

onMounted(load)
</script>

<style scoped>
.directory { padding: 20px; }
.toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.toolbar h2 { margin: 0 auto 0 0; }
.filters { margin-bottom: 16px; }
.order-hint { margin-left: 10px; color: var(--el-text-color-secondary); }
.unassigned { padding: 0; list-style: none; }
.unassigned li { display: flex; align-items: center; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
</style>
