// Files are handed to the normal grading form in memory for explicit confirmation.
let draft: { subject: string; files: File[] } | undefined
export function stagePaperUpload(subject: string, files: File[]) { draft = { subject, files } }
export function takePaperUpload() {
  const staged = draft
  draft = undefined
  return staged
}

export interface SavedUploadDraft {
  title: string
  examTime?: string
  subject: string
  paperFiles: File[]
  answerFiles: File[]
}

async function draftStore<T>(
  mode: IDBTransactionMode,
  action: (store: IDBObjectStore) => IDBRequest<T>,
): Promise<T> {
  const database = await new Promise<IDBDatabase>((resolve, reject) => {
    const opening = indexedDB.open('ailearn-upload-drafts', 1)
    opening.onupgradeneeded = () => opening.result.createObjectStore('drafts')
    opening.onsuccess = () => resolve(opening.result)
    opening.onerror = () => reject(opening.error)
  })
  try {
    return await new Promise<T>((resolve, reject) => {
      const transaction = database.transaction('drafts', mode)
      const request = action(transaction.objectStore('drafts'))
      transaction.oncomplete = () => resolve(request.result)
      transaction.onabort = () => reject(transaction.error)
    })
  } finally {
    database.close()
  }
}

export function readUploadDraft(accountId: string): Promise<SavedUploadDraft | undefined> {
  return draftStore('readonly', store => store.get(accountId))
}

export function saveUploadDraft(accountId: string, data: SavedUploadDraft) {
  return draftStore('readwrite', store => store.put(data, accountId))
}

export function discardUploadDraft(accountId: string) {
  return draftStore('readwrite', store => store.delete(accountId))
}
