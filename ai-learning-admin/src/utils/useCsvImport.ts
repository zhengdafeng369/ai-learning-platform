import { ref, shallowRef, watch } from 'vue'

/** CSV 在浏览器内按 UTF-8 解码并校验，接口只接收结构化记录。 */
export function useCsvImport<T>(parse: (contents: string) => T) {
  const file = shallowRef<File>()
  const records = shallowRef<T>()
  const error = ref('')
  const checking = ref(false)

  watch(file, async (selected, _, onCleanup) => {
    let active = true
    onCleanup(() => { active = false })
    records.value = undefined
    error.value = ''
    checking.value = !!selected
    if (!selected) return
    try {
      if (!/\.csv$/i.test(selected.name) || !selected.size || selected.size > 256 * 1024) {
        throw new Error('请选择非空且不超过 256 KB 的 CSV 文件')
      }
      const bytes = await selected.arrayBuffer()
      if (!active) return
      let contents: string
      try { contents = new TextDecoder('utf-8', { fatal: true }).decode(bytes) }
      catch { throw new Error('请将文件保存为 CSV UTF-8 后重新选择') }
      if (contents.includes('\0')) throw new Error('文件包含无效的二进制内容')
      records.value = parse(contents)
    } catch (cause) {
      if (active) error.value = cause instanceof Error ? cause.message : 'CSV 文件检查失败'
    } finally {
      if (active) checking.value = false
    }
  }, { flush: 'sync' })
  return { file, records, error, checking }
}
