// 英语作文批改的共享逻辑：模板填充、输出归一、契约校验、模型调用与统计。
// 试点脚本（essay-pilot.mjs）与校准脚本（essay-calibrate.mjs）共用，避免两套实现漂移。
import { execFileSync } from 'node:child_process'

export const ERR_TYPES = new Set(['spelling', 'morphology', 'collocation', 'pos', 'semantics', 'unknown'])
/** 维度 key 固定枚举：模型会自造 languageAccuracy / lexisSyntax 之类的名字，必须拦住。 */
export const DIM_KEYS = ['content', 'accuracy', 'vocab', 'cohesion']

export const hasChinese = text => /[\u4e00-\u9fa5]/.test(String(text || ''))

/**
 * 词数统计：中文没有空格分隔，整段按空格切分会把 160 字作文算成 1 个词，
 * 导致字数不足与整篇重写双双误判，因此按「一个汉字≈一个词」折算。
 */
export function wordCount(text) {
  const raw = String(text || '').trim()
  if (!raw) return 0
  const cjk = (raw.match(/[\u4e00-\u9fa5]/g) || []).length
  const latin = raw.replace(/[\u4e00-\u9fa5]/g, ' ').trim().split(/\s+/).filter(Boolean).length
  return cjk + latin
}

export function parseJson(raw) {
  const text = String(raw || '').trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim()
  try { return JSON.parse(text) } catch { return null }
}

/** 总分由服务端用维度分重算，不采信模型自己写的主分。 */
export function normalizeScore(review) {
  if (!review || !Array.isArray(review.dimensions) || !review.dimensions.length) return review
  const sum = review.dimensions.reduce((acc, dim) => acc + Number(dim.score || 0), 0)
  const rounded = Math.round(sum * 2) / 2
  if (Number(review.score) !== rounded) {
    review.rawScore = review.score
    review.score = rounded
  }
  return review
}

/** 档位由服务端按分数重算，统一为「三档 7-9」一种格式。 */
export const BANDS = {
  15: [[13, 15, '一档'], [10, 12, '二档'], [7, 9, '三档'], [4, 6, '四档'], [1, 3, '五档']],
  25: [[21, 25, '一档'], [16, 20, '二档'], [11, 15, '三档'], [6, 10, '四档'], [1, 5, '五档']],
}

export function normalizeBand(review, fullScore) {
  const table = BANDS[fullScore]
  if (!review || !table) return review
  const score = Number(review.score)
  // 只按「下限」比较：9.8 这类半档值归入较低档，不会落空。
  const hit = table.find(([min]) => score >= min)
  review.band = hit ? `${hit[2]} ${hit[0]}-${hit[1]}` : '未达档 0-0'
  review.bandRange = hit ? `${hit[0]}-${hit[1]}` : '0-0'
  review.bandSource = 'server'
  return review
}

export function median(values) {
  if (!values.length) return null
  const sorted = [...values].sort((a, b) => a - b)
  const mid = Math.floor(sorted.length / 2)
  return sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2
}

/** 模板里 ## USER 之后是实际请求体，占位符用 {name} 形式。 */
export function templateBody(markdown) {
  const idx = markdown.indexOf('## USER')
  return idx >= 0 ? markdown.slice(idx + '## USER'.length).trim() : markdown
}

export function fill(template, sample) {
  const map = {
    stage: sample.stage,
    fullScore: String(sample.fullScore),
    bands: sample.bands,
    prompt: sample.prompt,
    keyPoints: sample.keyPoints,
    minWords: String(sample.minWords),
    wordCount: String(wordCount(sample.text)),
    studentText: sample.text,
    w_content: String(sample.fullScore * 0.25),
    w_accuracy: String(sample.fullScore * 0.3),
    w_vocab: String(sample.fullScore * 0.25),
    w_cohesion: String(sample.fullScore * 0.2),
  }
  return template.replace(/\{(\w+)\}/g, (raw, key) => (key in map ? map[key] : raw))
}

/**
 * 通用契约校验：任何一条不通过都算无效。
 * 边界样例（空白卷、非英语作答等）的额外断言由调用方追加。
 */
export function validateCore(review, sample) {
  const problems = []
  if (!review || typeof review !== 'object') return ['无法解析为 JSON']
  const dims = Array.isArray(review.dimensions) ? review.dimensions : []
  if (!dims.length) problems.push('缺 dimensions')
  const badKeys = dims.map(dim => dim.key).filter(key => !DIM_KEYS.includes(key))
  if (badKeys.length) problems.push(`维度 key 越界: ${[...new Set(badKeys)].join(',')}`)
  if (dims.length && dims.length !== DIM_KEYS.length) problems.push(`维度数量应为 ${DIM_KEYS.length}，实际 ${dims.length}`)
  const sum = dims.reduce((acc, d) => acc + Number(d.score || 0), 0)
  if (Math.abs(sum - Number(review.score)) > 0.5) problems.push(`维度分之和 ${sum} 与总分 ${review.score} 不自洽`)
  if (review.rawScore !== undefined && Math.abs(Number(review.rawScore) - Number(review.score)) > 2) {
    problems.push(`模型原始总分偏离过大: ${review.rawScore}`)
  }
  if (Number(review.score) > sample.fullScore) problems.push('总分超过满分')
  if (!hasChinese(review.nextAction)) problems.push('nextAction 必须为中文')
  if (/返回|供教师|批改结果/.test(String(review.nextAction || ''))) problems.push('nextAction 退化为指令复述')
  const explain = [...(review.improvements || []).map(item => item.text), ...(review.strengths || []),
    ...dims.map(item => item.note)].filter(Boolean)
  if (explain.length && explain.some(text => !hasChinese(text))) problems.push('说明性字段必须为中文')
  if (!review.band) problems.push('缺 band')
  if (!Array.isArray(review.improvements) || !review.improvements.length) problems.push('缺 improvements')
  if (Array.isArray(review.improvements) && review.improvements.length > 3) problems.push('improvements 超过 3 条')
  const badTypes = (review.errors || []).map(e => e.type).filter(t => !ERR_TYPES.has(t))
  if (badTypes.length) problems.push(`错误类型越界: ${[...new Set(badTypes)].join(',')}`)
  // 判「整篇重写」必须用同一单位比较，否则一个正常英文句子就会超过阈值。
  const fixedWords = (review.errors || []).map(item => wordCount(String(item.fixed || '')))
  const longestFixed = fixedWords.length ? Math.max(...fixedWords) : 0
  const fixedTotal = fixedWords.reduce((acc, n) => acc + n, 0)
  const articleWords = wordCount(sample.text)
  if (articleWords && (longestFixed > articleWords * 0.8 || fixedTotal > articleWords * 1.2)) {
    problems.push('疑似整篇重写')
  }
  if (!['high', 'medium', 'low'].includes(review.confidence)) problems.push('confidence 取值非法')
  return problems
}

/**
 * 单次调用模型：用 curl 而不是 fetch——本机代理环境下 Node 的 undici 会 ECONNRESET；
 * 代理对长连接会间歇性 reset，因此强制 HTTP/1.1 且对传输失败退避重试。
 */
export async function callModel({ template, sample, base, key, model, timeout = '90', temperature = 0.1 }) {
  const body = {
    model,
    temperature,
    response_format: { type: 'json_object' },
    messages: [
      { role: 'system', content: '你是英语阅卷老师，只输出 JSON，不输出任何解释或 Markdown。' },
      { role: 'user', content: fill(template, sample) },
    ],
  }
  let lastErr = ''
  for (let attempt = 1; attempt <= 3; attempt++) {
    let out
    try {
      out = execFileSync('curl', [
        '-sS', '-m', timeout, '--http1.1',
        `${base}/chat/completions`,
        '-H', 'Content-Type: application/json',
        '-H', `Authorization: Bearer ${key}`,
        '--data-binary', '@-',
      ], { input: JSON.stringify(body), encoding: 'utf8', maxBuffer: 8 * 1024 * 1024 })
    } catch (err) {
      lastErr = String(err.message).slice(0, 100)
      if (attempt < 3) await new Promise(done => setTimeout(done, 2500))
      continue
    }
    const data = parseJson(out)
    if (!data) { lastErr = `响应非 JSON: ${String(out).slice(0, 100)}`; continue }
    if (data.error) return { review: null, problems: [`接口错误: ${String(data.error.message || JSON.stringify(data.error)).slice(0, 120)}`] }
    const review = normalizeBand(normalizeScore(parseJson(data?.choices?.[0]?.message?.content)), sample.fullScore)
    return { review, problems: validateCore(review, sample) }
  }
  return { review: null, problems: [`传输失败(3 次重试): ${lastErr}`] }
}

/** 平均排名（并列取平均），用于 Spearman。 */
export function ranks(values) {
  const sorted = values.map((value, index) => ({ value, index })).sort((a, b) => a.value - b.value)
  const result = new Array(values.length)
  let i = 0
  while (i < sorted.length) {
    let j = i
    while (j + 1 < sorted.length && sorted[j + 1].value === sorted[i].value) j++
    const rank = (i + j) / 2 + 1
    for (let k = i; k <= j; k++) result[sorted[k].index] = rank
    i = j + 1
  }
  return result
}

/** Spearman 等级相关：样本少于 3 或某一侧完全无变化时返回 null，不硬给结论。 */
export function spearman(xs, ys) {
  if (xs.length !== ys.length || xs.length < 3) return null
  const rx = ranks(xs)
  const ry = ranks(ys)
  const d2 = rx.reduce((acc, rank, index) => acc + (rank - ry[index]) ** 2, 0)
  const n = xs.length
  const rho = 1 - (6 * d2) / (n * (n * n - 1))
  return Number.isFinite(rho) ? Math.round(rho * 1000) / 1000 : null
}
