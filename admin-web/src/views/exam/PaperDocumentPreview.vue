<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { openDocument } from './paperDocument'

/**
 * 原卷预览弹窗：PDF 用内联 iframe，Word 用 docx-preview 在浏览器里渲染成页。
 * 只做「看」和「打印」，不改动任何数据；blob 由调用方下载后传入。
 */
const props = defineProps<{ modelValue: boolean; title: string; blob: Blob | null }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })

const loading = ref(false)
const failure = ref('')
const pdfUrl = ref('')
const frame = ref<HTMLIFrameElement>()
const docxHost = ref<HTMLElement>()
const docxStyle = ref<HTMLElement>()
/** 已经渲染过的 blob，避免同一份文件重复解析。 */
let rendered: Blob | null = null
/** pdfUrl 对应的 blob，换成另一份 PDF 时需要重建 object URL。 */
let pdfSource: Blob | null = null

function resetPdf() {
  if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value)
  pdfUrl.value = ''
  pdfSource = null
}

async function render() {
  const blob = props.blob
  if (!blob) return
  failure.value = ''
  if (blob.type === 'application/pdf') {
    if (pdfSource !== blob) {
      resetPdf()
      pdfUrl.value = URL.createObjectURL(blob)
      pdfSource = blob
    }
    return
  }
  if (pdfUrl.value) resetPdf()
  if (rendered === blob || !docxHost.value || !docxStyle.value) return
  loading.value = true
  try {
    const { renderAsync } = await import('docx-preview')
    docxHost.value.innerHTML = ''
    docxStyle.value.innerHTML = ''
    await renderAsync(blob, docxHost.value, docxStyle.value, { inWrapper: true, breakPages: true })
    rendered = blob
  } catch (cause) {
    failure.value = cause instanceof Error ? cause.message : '无法预览该 Word 原卷，请下载后查看'
  } finally {
    loading.value = false
  }
}

watch(() => [props.modelValue, props.blob] as const, async ([open]) => {
  if (!open) return
  await nextTick()
  await render()
})

onUnmounted(resetPdf)

/** 打印：PDF 交给浏览器内置阅读器；Word 把渲染结果复制到新窗口，避免把整个后台页面打进纸里。 */
function print() {
  if (pdfUrl.value) {
    frame.value?.contentWindow?.print()
    return
  }
  if (!docxHost.value || !docxStyle.value) return
  const win = window.open('', '_blank')
  if (!win) {
    ElMessage.warning('浏览器拦截了新窗口，请允许弹窗后重试，或先下载原卷再打印')
    return
  }
  win.document.write(`<!doctype html><html><head><meta charset="utf-8"><title>${props.title || '原卷'}</title>
<style>body{margin:0;background:#fff}</style>${docxStyle.value.innerHTML}</head>
<body>${docxHost.value.innerHTML}</body></html>`)
  win.document.close()
  win.focus()
  win.print()
}

function download() {
  if (!props.blob) return
  openDocument(props.blob, props.title)
}
</script>

<template>
  <el-dialog v-model="visible" :title="title || '原卷预览'" width="min(1100px, 96vw)" top="4vh" append-to-body
    destroy-on-close @opened="render">
    <div v-loading="loading" class="paper-doc-preview">
      <el-alert v-if="failure" :title="failure" type="error" :closable="false" />
      <iframe v-else-if="pdfUrl" ref="frame" :src="pdfUrl" title="原卷 PDF 预览" class="paper-doc-preview-pdf" />
      <div v-else class="paper-doc-preview-word">
        <div ref="docxStyle" />
        <div ref="docxHost" />
      </div>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button @click="download">下载原卷</el-button>
      <el-button type="primary" @click="print">打印</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.paper-doc-preview-pdf { width: 100%; height: 72vh; border: 0; }
.paper-doc-preview-word { max-height: 72vh; overflow: auto; background: #f2f3f5; }
</style>
