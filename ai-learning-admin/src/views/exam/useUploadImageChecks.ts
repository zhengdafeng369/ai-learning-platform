import { computed, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { inspectUploadImage, paperImageRules } from './uploadImageQuality'

export async function confirmImageWarnings(warnings: string[]) {
  if (!warnings.length) return true
  return ElMessageBox.confirm(warnings.join('\n'), '图片可能影响识别', {
    type: 'warning', customClass: 'upload-image-quality-confirm',
    confirmButtonText: '仍然继续', cancelButtonText: '返回更换',
  }).then(() => true, () => false)
}

/** 选文件后开始检查，提交时复用同一批结果；删除或换图后作废旧批次。 */
export function useUploadImageChecks(files: () => ReadonlyArray<File | undefined>, rules = paperImageRules) {
  const checking = ref(false)
  const issues = ref<string[]>([])
  const errors = ref<string[]>([])
  const selectedBytes = computed(() => files().reduce((total, file) => total + (file?.size ?? 0), 0))
  // 给 multipart 的边界和表单字段留出余量。
  const tooLarge = computed(() => selectedBytes.value > 100 * 1024 * 1024 - 64 * 1024)

  watch(files, async (selected, _, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    checking.value = !!selected.length
    errors.value = []
    issues.value = []
    const result = await Promise.all(selected.map(async file => {
      if (!file) return { error: '文件无法读取，请重新选择' }
      try {
        return { warnings: (await inspectUploadImage(file, rules)).map(issue => `${file.name}：${issue}`) }
      } catch (error) {
        return { error: `${file.name}：${error instanceof Error ? error.message : '检查失败'}` }
      }
    }))
    if (!current) return
    errors.value = result.flatMap(item => item.error ? [item.error] : [])
    issues.value = result.flatMap(item => item.warnings ?? [])
    checking.value = false
  }, { flush: 'sync' })
  return { checking, issues, errors, tooLarge,
    canSubmit: computed(() => !checking.value && !errors.value.length && !tooLarge.value) }
}
