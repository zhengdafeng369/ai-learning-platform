<script setup lang="ts">
import { computed } from 'vue'
import katex from 'katex'
import 'katex/dist/katex.min.css'

const props = defineProps<{ text?: string | null; chemistry?: boolean }>()
type Segment = { text: string; html?: string }

function formula(source: string, expression: string): Segment {
  // OCR sometimes includes a quotation mark just inside the math delimiters.
  let tex = expression.trim().replace(/^[“”‘’]+|[“”‘’]+$/g, '').trim()
    .replace(/−/g, '-')
    .replace(/\\[ \t]+(?=circ\b)/g, '\\')
    .replace(/\\wideparen\b/g, '\\overgroup')
    .replace(/\\parallelogram\b/g, '\\unicodeParallelogram')
  // The OCR can leave a lone scalable delimiter at the end of a math span.
  const left = (tex.match(/\\left\b/g) || []).length
  const right = (tex.match(/\\right\b/g) || []).length
  if (!left || !right) tex = tex.replace(/\\(?:left|right)(?=[ \t]*[()[\]|.])/g, '')
  if (!tex) return { text: source }

  try {
    return {
      text: source,
      html: katex.renderToString(tex, {
        trust: false,
        macros: { '\\unicodeParallelogram': '\\mathord{\\text{▱}}' },
        strict: 'ignore',
        throwOnError: true,
        maxExpand: 250,
        maxSize: 12
      })
    }
  } catch {
    return { text: source }
  }
}

function appendMath(segments: Segment[], value: string) {
  // Older model results sometimes omit the math delimiters around an equation.
  const candidates = /[a-zA-Z0-9\\{}^_+\-−*/=()[\].,'| \t]+/g
  let start = 0
  for (const match of value.matchAll(candidates)) {
    const chunk = match[0].trim().replace(/^[A-H]\.[ \t]+(?=[−+\-\d\\])/, '')
    if (!/\\(?:sqrt|frac|times|div|pm|cdot|angle|triangle|left|right|pi|alpha|beta|leq|geq|approx|parallel|wideparen|parallelogram)\b|\\[ \t]*circ\b|\^[ \t]*[{+\-−\d]/.test(chunk)) continue

    const index = match.index + match[0].indexOf(chunk)
    if (index > start) segments.push({ text: value.slice(start, index) })
    segments.push(formula(chunk, chunk))
    start = index + chunk.length
  }
  if (start < value.length) segments.push({ text: value.slice(start) })
}

// Match only recognized chemistry tokens outside existing TeX spans.
const atom = '(?:[A-Z][a-z]?)'
const atomCount = String.raw`(?:\s*_\s*(?:\{\s*\d+\s*\}|\d+)|\d+|[₀-₉]+)?`
const unit = `${atom}${atomCount}`
const group = String.raw`(?:${unit}|\((?:\s*${unit})+\)${atomCount}|\[(?:\s*${unit})+\]${atomCount})`
const phase = String.raw`(?:\s*\(\s*(?:aq|s|l|g)\s*\))`
const charge = String.raw`(?:\s*\^\s*(?:\{\s*(?:\d+[+\-−]|[+\-−])\s*\}|\d*[+\-−])|[⁰¹²³⁴⁵⁶⁷⁸⁹]*[⁺⁻])`
const molecule = new RegExp(String.raw`(?<![A-Za-z_])(?:${group}(?:\s*${group})*)${charge}?${phase}?(?![A-Za-z0-9_])`, 'g')
const chemistryToken = /\d+(?:\.\d+)?\s*mol(?:\s*\/\s*L|\s*[·⋅・]?\s*L(?:\s*(?:⁻¹|\^\s*(?:\{\s*[-−]\s*1\s*\}|\(\s*[-−]\s*1\s*\)|[-−]\s*1)))?)?|\d+(?:\.\d+)?(?:\s*(?:℃|°\s*C)|\s*C(?=\s*(?:时|下|[，,。]))|\s+C\b)|(?:[Δ△]\s*H|AH)\s*[<>＝=＜＞]\s*[-−]?\d+(?:\.\d+)?|(?<![\w])p_\{?\d+\}?(?:\s*[<>＝=＜＞]\s*p_\{?\d+\}?)*|[⇌↔→←]|\\rightleftharpoons\b/g

function chemicalFormula(source: string) {
  const compact = source.replace(/\s+/g, '')
  const charged = new RegExp(charge + '(?=' + phase + '?$)').exec(compact)
  const body = charged ? compact.slice(0, charged.index) + compact.slice(charged.index + charged[0].length) : compact
  const phaseMatch = new RegExp(phase + '$').exec(body)
  const molecular = phaseMatch ? body.slice(0, phaseMatch.index) : body
  const subscript = molecular.replace(/_?\{?(\d+)\}?|([₀-₉]+)/g, (_match, digits, unicode) =>
    '_{' + (digits ?? Array.from(unicode, (digit: string) => '₀₁₂₃₄₅₆₇₈₉'.indexOf(digit)).join('')) + '}')
  const exponent = charged?.[0].replace(/[\^{}]/g, '')
    .replace(/[⁰¹²³⁴⁵⁶⁷⁸⁹]/g, digit => String('⁰¹²³⁴⁵⁶⁷⁸⁹'.indexOf(digit)))
    .replace(/⁺/g, '+').replace(/[⁻−]/g, '-')
  return '\\mathrm{' + subscript + '}' + (exponent ? '^{' + exponent + '}' : '')
    + (phaseMatch ? '\\mathrm{' + phaseMatch[0] + '}' : '')
}

function appendText(segments: Segment[], value: string) {
  if (!props.chemistry) {
    appendMath(segments, value)
    return
  }
  const tokens = [...value.matchAll(chemistryToken), ...value.matchAll(molecule)]
    .sort((a, b) => a.index - b.index || b[0].length - a[0].length)
  let start = 0
  for (const token of tokens) {
    const raw = token[0]
    if (token.index < start) continue
    let tex: string
    if (raw.includes('mol')) {
      const number = /^\d+(?:\.\d+)?/.exec(raw)?.[0]
      const liters = /L/.test(raw)
      const perLiter = /\/|\^|⁻¹/.test(raw)
      tex = `${number}\\,\\mathrm{mol}${liters ? perLiter ? '\\,\\cdot\\,\\mathrm{L}^{-1}' : '\\,\\mathrm{L}' : ''}`
    } else if (/^\d/.test(raw)) {
      tex = `${raw.match(/^\d+(?:\.\d+)?/)?.[0]}\\,{}^\\circ\\mathrm{C}`
    } else if (/^(?:[Δ△]\s*H|AH)/.test(raw)) {
      tex = raw.replace(/^(?:[Δ△]\s*H|AH)/, '\\Delta H').replace(/[＜＞＝]/g, c => ({ '＜': '<', '＞': '>', '＝': '=' })[c]!)
    } else if (/^p_/.test(raw)) {
      tex = raw.replace(/_\{?(\d+)\}?/g, '_{$1}').replace(/[＜＞＝]/g, c => ({ '＜': '<', '＞': '>', '＝': '=' })[c]!)
    } else if (raw === '\\rightleftharpoons') {
      tex = raw
    } else if (/^[⇌↔→←]$/.test(raw)) {
      tex = ({ '⇌': '\\rightleftharpoons', '↔': '\\leftrightarrow', '→': '\\rightarrow', '←': '\\leftarrow' })[raw]!
    } else {
      // Single capital letters in prose/options are not chemical formulas.
      if (!/[\d(₀-₉⁺⁻^]/.test(raw)) continue
      tex = chemicalFormula(raw)
    }
    appendMath(segments, value.slice(start, token.index))
    segments.push(formula(raw, tex))
    start = token.index + raw.length
  }
  appendMath(segments, value.slice(start))
}

const segments = computed(() => {
  const value = props.text ?? ''
  const parts: Segment[] = []
  const delimited = /\$\$([\s\S]+?)\$\$|\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|(?<![\\$])\$(?!\$)([^$\n]+?)\$(?!\$)/g
  let start = 0
  for (const match of value.matchAll(delimited)) {
    appendText(parts, value.slice(start, match.index))
    parts.push(formula(match[0], match.slice(1).find(group => group !== undefined) ?? ''))
    start = match.index + match[0].length
  }
  appendText(parts, value.slice(start))
  return parts
})
</script>

<template>
  <span class="math-text"><template v-for="(segment, index) in segments" :key="index"><span v-if="segment.html" class="formula" v-html="segment.html"></span><template v-else>{{ segment.text }}</template></template></span>
</template>

<style scoped>
.math-text { white-space: pre-wrap; overflow-wrap: anywhere; }
.formula { display: inline-block; max-width: 100%; overflow-x: auto; vertical-align: middle; }
</style>
