export function practiceFailure(reason?: string) {
  if (reason === '试卷 OCR 失败' || !reason?.trim()) {
    return '试卷识别未完成。可用原图重新批改；若仍失败，请将记录编号提供给管理员。'
  }
  if (/^\s*(?:access[\s_-]*denied|forbidden|permission[\s_-]*denied)[.!。]?\s*$/i.test(reason)) {
    return '批改请求被拒绝，当前记录未注明是哪个服务拒绝了访问。请将记录编号提供给管理员，由管理员核查接口权限后重新批改。'
  }
  return reason
}
