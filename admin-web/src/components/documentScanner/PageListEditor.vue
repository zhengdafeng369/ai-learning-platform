<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, Delete, Plus } from '@element-plus/icons-vue'
import type { UploadUserFile } from 'element-plus'
import { uploadScan } from './uploadScan'

/**
 * 图片页列表编辑器：缩略图预览、删除、上移/下移，以及在本页前/后插入新页。
 * 拍照插入交给父组件打开扫描弹窗（emit insert-scan），本地图片直接在这里选择并插入。
 */
const files = defineModel<UploadUserFile[]>('files', { required: true })
withDefaults(defineProps<{ disabled?: boolean }>(), { disabled: false })
const emit = defineEmits<{ preview: [file: UploadUserFile]; 'insert-scan': [index: number] }>()

const localInput = ref<HTMLInputElement>()
let pendingLocalIndex: number | null = null

// 缩略图 URL 按 uid 缓存，列表变化时回收已移除项的 URL。
const urls = new Map<UploadUserFile['uid'], string>()

function thumbUrl(file: UploadUserFile) {
  if (!file.raw) return ''
  let url = urls.get(file.uid)
  if (!url) {
    url = URL.createObjectURL(file.raw)
    urls.set(file.uid, url)
  }
  return url
}

watch(() => files.value.map(file => file.uid), uids => {
  const alive = new Set(uids)
  for (const [uid, url] of urls) {
    if (!alive.has(uid)) {
      URL.revokeObjectURL(url)
      urls.delete(uid)
    }
  }
}, { immediate: true })

onBeforeUnmount(() => {
  for (const url of urls.values()) URL.revokeObjectURL(url)
  urls.clear()
})

function move(index: number, offset: number) {
  const target = index + offset
  if (target < 0 || target >= files.value.length) return
  const next = [...files.value]
  ;[next[index], next[target]] = [next[target], next[index]]
  files.value = next
}

function remove(index: number) {
  files.value = files.value.filter((_, current) => current !== index)
}

function onInsertCommand(index: number, command: string) {
  const at = command.endsWith('after') ? index + 1 : index
  if (command.startsWith('scan')) {
    emit('insert-scan', at)
    return
  }
  pendingLocalIndex = at
  localInput.value?.click()
}

function onLocalFiles(event: Event) {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? []).filter(file => file.type.startsWith('image/'))
  input.value = ''
  if (!picked.length) return
  const at = Math.min(pendingLocalIndex ?? files.value.length, files.value.length)
  pendingLocalIndex = null
  const next = [...files.value]
  next.splice(at, 0, ...picked.map(uploadScan))
  files.value = next
}
</script>

<template>
  <div class="page-editor">
    <input ref="localInput" type="file" accept=".jpg,.jpeg,.png,.bmp,image/*" multiple hidden @change="onLocalFiles" />
    <div v-if="files.length" class="page-grid">
      <div v-for="(file, index) in files" :key="file.uid" class="page-card">
        <button type="button" class="page-thumb" :disabled="disabled" :aria-label="`预览第 ${index + 1} 页`"
          @click="emit('preview', file)">
          <img :src="thumbUrl(file)" :alt="`第 ${index + 1} 页缩略图`" />
          <span class="page-badge">第 {{ index + 1 }} 页</span>
        </button>
        <div class="page-ops">
          <el-button circle size="small" :icon="ArrowUp" :disabled="disabled || index === 0" aria-label="上移" title="上移"
            @click="move(index, -1)" />
          <el-button circle size="small" :icon="ArrowDown" :disabled="disabled || index === files.length - 1"
            aria-label="下移" title="下移" @click="move(index, 1)" />
          <el-dropdown trigger="click" :disabled="disabled"
            @command="(command: string) => onInsertCommand(index, command)">
            <el-button circle size="small" :icon="Plus" :disabled="disabled" aria-label="在此页插入" title="在此页插入" />
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="scan-before">在本页前拍照插入</el-dropdown-item>
                <el-dropdown-item command="scan-after">在本页后拍照插入</el-dropdown-item>
                <el-dropdown-item command="local-before" divided>在本页前选本地图片</el-dropdown-item>
                <el-dropdown-item command="local-after">在本页后选本地图片</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button circle size="small" type="danger" plain :icon="Delete" :disabled="disabled" aria-label="删除本页"
            title="删除本页" @click="remove(index)" />
        </div>
      </div>
    </div>
    <p v-else class="page-empty">还没有图片，请使用「拍照扫描」或「上传本地图片」添加。</p>
  </div>
</template>

<style scoped>
.page-editor { width: 100%; }
.page-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(120px, 1fr)); gap: 10px; }
.page-card { display: grid; gap: 6px; padding: 6px; border: 1px solid #d1d5db; border-radius: 10px; background: #f9fafb; }
.page-thumb { position: relative; display: block; padding: 0; border: 0; background: transparent; cursor: pointer; }
.page-thumb:disabled { cursor: not-allowed; }
.page-thumb img { display: block; width: 100%; aspect-ratio: 3 / 4; object-fit: cover; border-radius: 6px; background: #fff; }
.page-badge { position: absolute; left: 4px; top: 4px; padding: 1px 6px; border-radius: 999px; background: rgb(17 24 39 / 72%); color: #fff; font-size: 11px; line-height: 1.6; }
.page-ops { display: flex; justify-content: center; gap: 4px; }
.page-ops :deep(.el-button) { margin: 0; width: 28px; height: 28px; }
.page-empty { margin: 0; color: #9ca3af; font-size: 13px; }
</style>
