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
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  normalizeBand, median, templateBody, validateCore, callModel,
} from './essay-review-lib.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const TEMPLATE = join(here, '..', 'src', 'main', 'resources', 'prompts', 'essay-review.md')
const SAMPLES = process.env.ESSAY_SAMPLES
  ? resolve(process.env.ESSAY_SAMPLES)
  : join(here, 'essay-pilot-samples.json')
const RESULTS = process.env.ESSAY_RESULTS || '/tmp/essay-pilot-results.json'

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
const template = templateBody(readFileSync(TEMPLATE, 'utf8'))

const samples = JSON.parse(readFileSync(SAMPLES, 'utf8'))

// 输出契约校验：通用规则在共享模块，边界样例再追加场景断言。
function validate(review, sample) {
  const problems = validateCore(review, sample)
  // mock 用的是固定假响应，无法模拟「识别空白卷」这类语义能力，离线自检时跳过边界校验。
  if (review && typeof review === 'object' && sample.edge && !MOCK) {
    problems.push(...checkEdge(review, sample))
  }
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
  const { review, problems } = await callModel({
    template, sample, base: BASE, key: KEY, model: MODEL, timeout: TIMEOUT,
  })
  // 模型没给出可解析结果时直接返回传输/接口错误；给出结果才跑完整契约与边界断言。
  return review ? { review, problems: validate(review, sample) } : { review, problems }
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
