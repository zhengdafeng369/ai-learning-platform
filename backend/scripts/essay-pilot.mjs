// 英语作文批改试点：不改生产代码，直接调用模型跑固定样例，检查分数稳定性与输出契约。
// 用法：
//   DASHSCOPE_API_KEY=xxx node backend/scripts/essay-pilot.mjs
// 可选环境变量：
//   DASHSCOPE_BASE_URL  默认 https://dashscope.aliyuncs.com/compatible-mode/v1
//   ESSAY_MODEL         默认 qwen-plus
//   ESSAY_RUNS          每篇重复次数，默认 3
//   ESSAY_SAMPLES       样例文件路径，默认 essay-pilot-samples.json
//                       边界验收入手用 essay-pilot-edge-samples.json
//   ESSAY_RESULTS       结果输出路径，默认 /tmp/essay-pilot-results.json
// 退出码：0 通过；1 存在无效输出或分差超限；2 缺少密钥或样例
import { readFileSync, writeFileSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const TEMPLATE = join(here, '..', 'src', 'main', 'resources', 'prompts', 'essay-review.md')
const SAMPLES = process.env.ESSAY_SAMPLES
  ? resolve(process.env.ESSAY_SAMPLES)
  : join(here, 'essay-pilot-samples.json')
const RESULTS = process.env.ESSAY_RESULTS || '/tmp/essay-pilot-results.json'
const ERR_TYPES = new Set(['spelling', 'morphology', 'collocation', 'pos', 'semantics', 'unknown'])
// 维度 key 固定枚举：模型会自造 languageAccuracy / lexisSyntax 之类的名字，必须拦住。
const DIM_KEYS = ['content', 'accuracy', 'vocab', 'cohesion']
const hasChinese = text => /[\u4e00-\u9fa5]/.test(String(text || ''))

/**
 * 总分由服务端用维度分重算，不采信模型自己写的主分。
 * 首轮实测 3 次成功响应里有 2 次「维度分之和 ≠ 总分」，说明这是系统性问题。
 */
function normalizeScore(review) {
  if (!review || !Array.isArray(review.dimensions) || !review.dimensions.length) return review
  const sum = review.dimensions.reduce((acc, dim) => acc + Number(dim.score || 0), 0)
  const rounded = Math.round(sum * 2) / 2
  if (Number(review.score) !== rounded) {
    review.rawScore = review.score
    review.score = rounded
  }
  return review
}

/**
 * 档位由服务端按分数重算，不采信模型写法。
 * 实测同一份 25 分卷出现过 `16-20` 与 `二档` 两种格式，前端无法一致展示。
 */
const BANDS = {
  15: [[13, 15, '一档'], [10, 12, '二档'], [7, 9, '三档'], [4, 6, '四档'], [1, 3, '五档']],
  25: [[21, 25, '一档'], [16, 20, '二档'], [11, 15, '三档'], [6, 10, '四档'], [1, 5, '五档']],
}

function normalizeBand(review, fullScore) {
  const table = BANDS[fullScore]
  if (!review || !table) return review
  const score = Number(review.score)
  // 只按「下限」比较：分数可能是 9.8 这种半档值，落在 7-9 与 10-12 之间也要归入较低档。
  const hit = table.find(([min]) => score >= min)
  review.band = hit ? `${hit[2]} ${hit[0]}-${hit[1]}` : '未达档 0-0'
  review.bandRange = hit ? `${hit[0]}-${hit[1]}` : '0-0'
  review.bandSource = 'server'
  return review
}

function median(values) {
  if (!values.length) return null
  const sorted = [...values].sort((a, b) => a - b)
  const mid = Math.floor(sorted.length / 2)
  return sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2
}

const KEY = process.env.DASHSCOPE_API_KEY || ''
const BASE = (process.env.DASHSCOPE_BASE_URL || 'https://dashscope.aliyuncs.com/compatible-mode/v1').replace(/\/+$/, '')
const MODEL = process.env.ESSAY_MODEL || 'qwen-plus'
const RUNS = Number(process.env.ESSAY_RUNS || 3)
// mock 模式不需要密钥：用本地构造的响应验证「模板拼装 → 契约校验 → 重试 → 汇总」整条链路，
// 不验证模型批改质量（那必须有真实密钥与真实作文）。
const MOCK = process.env.ESSAY_MODE === 'mock'
// 单次请求超时（秒）。代理环境长连接易被重置，超时过长会让整轮卡死。
const TIMEOUT = process.env.ESSAY_TIMEOUT || '90'

if (!KEY && !MOCK) {
  console.log('缺少 DASHSCOPE_API_KEY，无法实跑。')
  console.log('用法: DASHSCOPE_API_KEY=<key> node backend/scripts/essay-pilot.mjs')
  console.log('离线自检: ESSAY_MODE=mock node backend/scripts/essay-pilot.mjs')
  process.exit(2)
}

// 模板里 ## USER 之后是实际请求体，占位符用 {name} 形式。
const template = (() => {
  const md = readFileSync(TEMPLATE, 'utf8')
  const idx = md.indexOf('## USER')
  return idx >= 0 ? md.slice(idx + '## USER'.length).trim() : md
})()

const samples = JSON.parse(readFileSync(SAMPLES, 'utf8'))

function wordCount(text) {
  const raw = String(text || '').trim()
  if (!raw) return 0
  // 中文没有空格分隔：若整段按空格切分，一篇 160 字的中文作文只会算出 1 个词，
  // 会让「字数不足」和「整篇重写」双双误判。这里按「一个汉字≈一个词」折算。
  const cjk = (raw.match(/[\u4e00-\u9fa5]/g) || []).length
  const latin = raw.replace(/[\u4e00-\u9fa5]/g, ' ').trim().split(/\s+/).filter(Boolean).length
  return cjk + latin
}

function fill(sample) {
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

function parseJson(raw) {
  const text = String(raw || '').trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim()
  try { return JSON.parse(text) } catch { return null }
}

// 输出契约校验：任何一条不通过都算无效，交给重试或标记失败。
function validate(review, sample) {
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
  // 判「整篇重写」必须用同一单位比较：原先拿订正句的字符数比原文的词数×0.8，
  // 一个正常英文句子就会超过阈值，导致合法订正被误判（三轮实测 6/9 次误判）。
  const fixedWords = (review.errors || []).map(item => wordCount(String(item.fixed || '')))
  const longestFixed = fixedWords.length ? Math.max(...fixedWords) : 0
  const fixedTotal = fixedWords.reduce((acc, n) => acc + n, 0)
  const articleWords = wordCount(sample.text)
  if (articleWords && (longestFixed > articleWords * 0.8 || fixedTotal > articleWords * 1.2)) {
    problems.push('疑似整篇重写')
  }
  if (!['high', 'medium', 'low'].includes(review.confidence)) problems.push('confidence 取值非法')
  // mock 用的是固定假响应，无法模拟「识别空白卷」这类语义能力，离线自检时跳过边界校验。
  if (sample.edge && !MOCK) problems.push(...checkEdge(review, sample))
  return problems
}

/**
 * 边界用例校验：这类输入不是考「分数多准」，而是考「无效作文不能被当成正常作文给分」。
 * 空白卷、通篇中文、严重字数不足、严重偏题如果拿到正常分数，比分数抖动危险得多。
 */
function edgeText(review) {
  const dims = Array.isArray(review.dimensions) ? review.dimensions : []
  return [
    ...dims.map(item => item.note),
    ...(review.errors || []).map(item => item.reason),
    ...(review.improvements || []).map(item => `${item.text} ${item.howTo}`),
    ...(review.strengths || []),
    review.nextAction,
    review.ocrWarning,
  ].filter(Boolean).join(' ')
}

function checkEdge(review, sample) {
  const edge = sample.edge
  const problems = []
  const text = edgeText(review)
  const missing = (edge.mustFlag || []).filter(pattern => !new RegExp(pattern).test(text))
  if (missing.length) problems.push(`未识别场景「${edge.label}」: 说明中缺少 ${missing.join(' / ')}`)
  if (edge.maxScore != null && Number(review.score) > edge.maxScore + 0.5) {
    problems.push(`「${edge.label}」总分应 ≤ ${edge.maxScore}，实际 ${review.score}`)
  }
  for (const cap of edge.caps || []) {
    const dim = (review.dimensions || []).find(item => item.key === cap.key)
    if (!dim) continue
    const limit = Number(sample.weights?.[cap.key] || 0) * cap.ratio
    if (Number(dim.score) > limit + 0.5) {
      problems.push(`「${edge.label}」${cap.key} 应 ≤ ${limit.toFixed(2)}，实际 ${dim.score}`)
    }
  }
  return problems
}

// mock 响应：按样例构造一份自洽的批改结果；第 1 篇首次调用故意返回不自洽分数，
// 用来验证「契约不通过就重试一次」这条路径真的生效。
const mockCalls = new Map()
function mockReview(sample) {
  const seen = (mockCalls.get(sample.id) || 0) + 1
  mockCalls.set(sample.id, seen)
  const dims = [
    { key: 'content', name: '内容要点', score: sample.fullScore * 0.2, full: sample.fullScore * 0.25, note: '缺少感受要点' },
    { key: 'accuracy', name: '语言准确性', score: sample.fullScore * 0.2, full: sample.fullScore * 0.3, note: '时态错误 3 处' },
    { key: 'vocab', name: '词汇与句式', score: sample.fullScore * 0.15, full: sample.fullScore * 0.25, note: '以简单句为主' },
    { key: 'cohesion', name: '篇章连贯', score: sample.fullScore * 0.1, full: sample.fullScore * 0.2, note: '衔接词单一' },
  ]
  const sum = dims.reduce((acc, d) => acc + d.score, 0)
  const broken = sample.id === samples[0].id && seen === 1
  return {
    score: broken ? Number((sum + 3).toFixed(1)) : Number(sum.toFixed(1)),
    fullScore: sample.fullScore,
    band: '三档',
    bandRange: '7-9',
    dimensions: dims,
    errors: [{ sentence: 'I go to the park yesterday.', fixed: 'I went to the park yesterday.',
      reason: 'yesterday 要求过去时', type: 'morphology' }],
    upgrades: [{ from: 'very happy', to: 'delighted', level: sample.stage, reason: '同义替换' }],
    strengths: ['要点基本齐全'],
    improvements: [{ priority: 1, text: '时态不一致', howTo: '写完全篇逐句确认时间' }],
    nextAction: '本周写 2 篇同类短文，只检查时态',
    confidence: 'medium',
    ocrWarning: null,
  }
}

async function callOnce(sample) {
  if (MOCK) {
    const review = mockReview(sample)
    return { review, problems: validate(review, sample) }
  }
  const body = {
    model: MODEL,
    temperature: 0.1,
    response_format: { type: 'json_object' },
    messages: [
      { role: 'system', content: '你是英语阅卷老师，只输出 JSON，不输出任何解释或 Markdown。' },
      { role: 'user', content: fill(sample) },
    ],
  }
  // 用 curl 而不是 fetch：本机处于代理环境时 Node 的 undici 不走系统代理，会 ECONNRESET。
  // 代理对长连接会间歇性 reset，因此强制 HTTP/1.1 且对传输失败重试（与契约重试分开）。
  let lastErr = ''
  for (let attempt = 1; attempt <= 3; attempt++) {
    let out
    try {
      out = execFileSync('curl', [
        '-sS', '-m', TIMEOUT, '--http1.1',
        `${BASE}/chat/completions`,
        '-H', 'Content-Type: application/json',
        '-H', `Authorization: Bearer ${KEY}`,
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
    return { review, problems: validate(review, sample) }
  }
  return { review: null, problems: [`传输失败(3 次重试): ${lastErr}`] }
}

const results = []
for (const sample of samples) {
  const runs = []
  for (let i = 0; i < RUNS; i++) {
    let attempt = await callOnce(sample)
    if (attempt.problems.length) {
      console.log(`  retry | ${sample.id} #${i + 1} | ${attempt.problems.join('; ')}`)
      attempt = await callOnce(sample) // 契约不通过时重试一次
    }
    runs.push(attempt)
    const s = attempt.review?.score ?? 'x'
    console.log(`${attempt.problems.length ? 'FAIL' : 'PASS'} | ${sample.id} #${i + 1} | score=${s} band=${attempt.review?.band ?? '-'} ${attempt.problems.join('; ')}`)
  }
  const scores = runs.map(r => Number(r.review?.score)).filter(n => Number.isFinite(n))
  const delta = scores.length > 1 ? Math.max(...scores) - Math.min(...scores) : null
  const finalScore = median(scores)
  // 产品口径：最终分取三次中位数，稳定性看「任一次与中位数的最大偏移」，而不是 max-min。
  const maxDev = finalScore == null ? null : Math.max(...scores.map(s => Math.abs(s - finalScore)))
  const valid = runs.every(r => r.problems.length === 0)
  results.push({
    id: sample.id, stage: sample.stage, fullScore: sample.fullScore, expectedBand: sample.expectedBand,
    scores, delta, finalScore, maxDev, valid,
    finalBand: finalScore == null ? null : normalizeBand({ score: finalScore }, sample.fullScore).band,
    bands: runs.map(r => r.review?.band ?? null),
    errorCounts: runs.map(r => (r.review?.errors || []).length),
    problems: runs.map(r => r.problems),
    lastReview: runs[runs.length - 1].review,
  })
}

writeFileSync(RESULTS, JSON.stringify(results, null, 2))
const unstable = results.filter(r => r.maxDev !== null && r.maxDev > 1)
const invalid = results.filter(r => !r.valid)
console.log('\n=== 汇总 ===')
for (const r of results) {
  console.log(`${r.id}: scores=${r.scores.join(',')} delta=${r.delta} 中位数=${r.finalScore} 最大偏移=${r.maxDev} 档位=${r.finalBand} valid=${r.valid}`)
}
console.log(`样例 ${results.length} 篇，无效 ${invalid.length} 篇，相对中位数偏移 >1 的 ${unstable.length} 篇`)
console.log(`结果已写入 ${RESULTS}`)
process.exit(invalid.length || unstable.length ? 1 : 0)
