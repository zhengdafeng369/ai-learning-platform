// 英语作文批改的离线校准：把模型打分与人工分对照，只出报告、不入库、不改生产数据。
// 用法：
//   DASHSCOPE_API_KEY=xxx CALIB_DATA=<文件> node backend/scripts/essay-calibrate.mjs
// 可选环境变量：
//   CALIB_RUNS    每篇重复次数，默认 1（校准看整体偏差，不必像试点那样取中位数）
//   CALIB_RESULTS 结果输出路径，默认 /tmp/essay-calibration.json
//   CALIB_MODE=mock 离线自检，用人工分造模型分，只验证统计口径与字段映射
//   ESSAY_TIMEOUT 单次请求超时秒数，默认 90
// 数据格式：JSON 数组或 CSV，必需字段 id、text、humanScore、fullScore；
//   可选 stage、prompt、keyPoints、minWords、bands（缺省按学段与满分补默认值）。
// 退出码：0 已产出报告；2 缺密钥或数据。
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, extname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { median, spearman, templateBody, validateCore, callModel } from './essay-review-lib.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const TEMPLATE = join(here, '..', 'src', 'main', 'resources', 'prompts', 'essay-review.md')
const DATA = process.env.CALIB_DATA ? resolve(process.env.CALIB_DATA) : ''
const RESULTS = process.env.CALIB_RESULTS || '/tmp/essay-calibration.json'
const KEY = process.env.DASHSCOPE_API_KEY || ''
const BASE = (process.env.DASHSCOPE_BASE_URL || 'https://dashscope.aliyuncs.com/compatible-mode/v1').replace(/\/+$/, '')
const MODEL = process.env.ESSAY_MODEL || 'qwen-plus'
const RUNS = Number(process.env.CALIB_RUNS || 1)
const TIMEOUT = process.env.ESSAY_TIMEOUT || '90'
const MOCK = process.env.CALIB_MODE === 'mock'

/** 满分对应的档位描述，缺省时补进 Prompt，保证模型看到完整评分标准。 */
const DEFAULT_BANDS = {
  15: '13-15 分：要点完整、语言准确丰富、衔接自然；10-12 分：要点完整、少量语言错误；7-9 分：要点基本完整、语言错误较多；4-6 分：要点缺失、影响理解；1-3 分：仅个别词句相关。',
  25: '21-25 分：与原文衔接紧密、情节合理、语言丰富准确；16-20 分：衔接较好、情节基本合理、有少量语言错误；11-15 分：情节尚可、语言错误较多但可读；6-10 分：情节不连贯、错误频繁；1-5 分：内容很少、难以理解。',
}

if (!DATA || (!MOCK && !KEY)) {
  console.log('缺少 CALIB_DATA，或缺少 DASHSCOPE_API_KEY。')
  console.log('用法: CALIB_DATA=<文件> DASHSCOPE_API_KEY=<key> node backend/scripts/essay-calibrate.mjs')
  console.log('离线自检: CALIB_MODE=mock CALIB_DATA=<文件> node backend/scripts/essay-calibrate.mjs')
  process.exit(2)
}

/** 极简 CSV 解析：支持双引号包裹与转义双引号，按表头映射字段。 */
function parseCsv(text) {
  const rows = []
  let cell = ''
  let row = []
  let quoted = false
  for (let i = 0; i < text.length; i++) {
    const ch = text[i]
    if (quoted) {
      if (ch === '"' && text[i + 1] === '"') { cell += '"'; i++ }
      else if (ch === '"') quoted = false
      else cell += ch
      continue
    }
    if (ch === '"') quoted = true
    else if (ch === ',') { row.push(cell); cell = '' }
    else if (ch === '\n') { row.push(cell); rows.push(row); row = []; cell = '' }
    else if (ch !== '\r') cell += ch
  }
  if (cell || row.length) { row.push(cell); rows.push(row) }
  if (!rows.length) return []
  const header = rows.shift().map(item => item.trim())
  return rows.filter(line => line.some(item => item.trim())).map(line => {
    const record = {}
    header.forEach((name, index) => { record[name] = (line[index] || '').trim() })
    return record
  })
}

/** 统一成 Prompt 需要的样例结构；缺省字段按满分与学段补齐，缺失必需字段返回 null。 */
function toSample(raw, index) {
  const fullScore = Number(raw.fullScore || 25)
  const text = String(raw.text || '')
  const humanScore = Number(raw.humanScore)
  if (!text.trim() || !Number.isFinite(humanScore)) return null
  return {
    id: String(raw.id || `essay-${index + 1}`),
    stage: raw.stage || '高中',
    fullScore,
    bands: raw.bands || DEFAULT_BANDS[fullScore] || DEFAULT_BANDS[25],
    prompt: raw.prompt || '根据题目要求写一篇英语短文。',
    keyPoints: raw.keyPoints || '按题目要求完成写作要点。',
    minWords: Number(raw.minWords || 80),
    humanScore,
    text,
  }
}

const raw = DATA ? readFileSync(DATA, 'utf8') : '[]'
const records = extname(DATA).toLowerCase() === '.csv' ? parseCsv(raw) : JSON.parse(raw)
const samples = records.map(toSample).filter(Boolean)
if (!samples.length) {
  console.log('数据为空或缺少 text / humanScore 字段，无法校准。')
  process.exit(2)
}

const template = templateBody(readFileSync(TEMPLATE, 'utf8'))
const results = []

for (const sample of samples) {
  const scores = []
  const problems = []
  for (let i = 0; i < RUNS; i++) {
    if (MOCK) {
      // mock 只验证统计口径：按人工分拆成四个维度，保持维度分之和等于总分，便于走通契约。
      const split = [0.25, 0.3, 0.25, 0.2]
      const dims = ['content', 'accuracy', 'vocab', 'cohesion'].map((key, index) => ({
        key, score: Math.round(sample.humanScore * split[index] * 2) / 2, note: '概要说明',
      }))
      const total = dims.reduce((acc, dim) => acc + dim.score, 0)
      const review = {
        score: total, fullScore: sample.fullScore, dimensions: dims,
        errors: [], strengths: ['要点齐全'],
        improvements: [{ text: '时态需统一', howTo: '逐句核对时间状语' }],
        nextAction: '本周写 1 篇同类短文，只检查时态', confidence: 'medium', band: '—',
      }
      scores.push(Number(review.score))
      problems.push(...validateCore(review, sample))
      continue
    }
    const { review, problems: issue } = await callModel({
      template, sample, base: BASE, key: KEY, model: MODEL, timeout: TIMEOUT,
    })
    if (!review) { problems.push(...issue); continue }
    problems.push(...(issue.length ? issue : validateCore(review, sample)))
    scores.push(Number(review.score))
  }
  const modelScore = median(scores)
  const diff = modelScore == null ? null : Math.round((modelScore - sample.humanScore) * 100) / 100
  results.push({
    id: sample.id, fullScore: sample.fullScore, humanScore: sample.humanScore,
    scores, modelScore, diff,
    valid: problems.length === 0, problems,
  })
  const shown = modelScore == null ? 'x' : modelScore
  console.log(`${problems.length ? 'FAIL' : 'OK  '} | ${sample.id} | 人工 ${sample.humanScore} / 模型 ${shown} | 差 ${diff ?? '-'}${problems.length ? ' | ' + problems.join('; ') : ''}`)
}

const scored = results.filter(item => item.modelScore != null)
const diffs = scored.map(item => item.diff)
const human = scored.map(item => item.humanScore)
const model = scored.map(item => item.modelScore)
const summary = {
  samples: results.length,
  scored: scored.length,
  invalid: results.filter(item => !item.valid).length,
  meanDiff: diffs.length ? Math.round((diffs.reduce((a, b) => a + b, 0) / diffs.length) * 100) / 100 : null,
  meanAbsDiff: diffs.length ? Math.round((diffs.reduce((a, b) => a + Math.abs(b), 0) / diffs.length) * 100) / 100 : null,
  spearman: spearman(model, human),
}
writeFileSync(RESULTS, JSON.stringify({ summary, results }, null, 2))
console.log('\n=== 汇总 ===')
console.log(`样本 ${summary.samples} 篇，可用 ${summary.scored} 篇，契约无效 ${summary.invalid} 篇`)
console.log(`平均偏差 ${summary.meanDiff ?? '-'}（正=模型偏松），平均绝对偏差 ${summary.meanAbsDiff ?? '-'}`)
console.log(`Spearman 等级相关 ${summary.spearman ?? '样本不足，不下结论'}`)
console.log(`结果已写入 ${RESULTS}`)
console.log('注意：人工分口径与本项目五档标准若不一致，Spearman 只能证明排序同向，不能证明档位一致。')
process.exit(0)
