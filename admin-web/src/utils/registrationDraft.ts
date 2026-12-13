type DraftValue = string | number | undefined

export function registrationDraft<T extends object, K extends keyof T>(key: string, form: T, fields: readonly K[]) {
  const storageKey = `ailearn:registration-draft:${key}`

  function clear() {
    try { sessionStorage.removeItem(storageKey) } catch { /* Storage can be disabled. */ }
  }

  function restore(overrides: Partial<Pick<T, K>> = {}) {
    try {
      const raw = sessionStorage.getItem(storageKey)
      if (!raw) return false
      const saved: unknown = JSON.parse(raw)
      if (!saved || typeof saved !== 'object') return false
      for (const field of fields) {
        const value = (saved as Record<keyof T, DraftValue>)[field]
        if (typeof value === 'string' || typeof value === 'number') form[field] = value as T[K]
      }
      Object.assign(form, overrides)
      return true
    } catch { return false }
  }

  function save() {
    const entries = fields.map(field => [field, form[field]] as const)
    if (!entries.some(([, value]) => value !== '' && value !== undefined
      && value !== 'INDEPENDENT_STUDENT')) {
      clear()
      return
    }
    try { sessionStorage.setItem(storageKey, JSON.stringify(Object.fromEntries(entries))) }
    catch { /* Registration remains usable without storage. */ }
  }

  return { clear, restore, save }
}
