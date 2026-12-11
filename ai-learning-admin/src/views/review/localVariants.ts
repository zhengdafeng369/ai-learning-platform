interface Variant { stem: string; answer: number; signature: string }
const generators: { match: RegExp; make: (a: number, b: number) => Omit<Variant, 'signature'> }[] = [
  { match: /^(零指数幂|零次幂)$/, make: (a, b) => ({
    stem: `计算 $(${a} - ${a + b})^0$ 的值。只填写数值。`, answer: 1
  }) },
  { match: /^(有理数的?加法|有理数加法运算)$/, make: (a, b) => ({ stem: `计算 $(-${a}) + ${b}$。`, answer: b - a }) },
  { match: /^(有理数的?减法|有理数减法运算)$/, make: (a, b) => ({ stem: `计算 $${a} - (-${b})$。`, answer: a + b }) },
  { match: /^(有理数的?乘法|有理数乘法运算)$/, make: (a, b) => ({ stem: `计算 $(-${a}) \\times ${b}$。`, answer: -a * b }) },
  { match: /^(有理数的?除法|有理数除法运算)$/, make: (a, b) => ({ stem: `计算 $(-${a * b}) \\div ${b}$。`, answer: -a }) },
  { match: /^(解一元一次方程|一元一次方程的解法|一元一次方程求解)$/, make: (a, b) => ({
    stem: `求方程 $${a}x + ${b} = ${a * (b - 1) + b}$ 中 $x$ 的值。`, answer: b - 1
  }) },
  { match: /^(三角形内角和|三角形的内角和|三角形内角和定理)$/, make: (a, b) => ({
    stem: `三角形两个内角分别是 $${30 + a}^\\circ$ 和 $${55 + b}^\\circ$，第三个内角是多少度？只填写数值。`,
    answer: 95 - a - b
  }) },
  { match: /^(两位数加一位数进位加法|两位数加一位数的进位加法)$/, make: (a, b) => {
    const first = 8 + a * 10
    const second = 3 + b % 7
    return { stem: `计算 $${first} + ${second}$。`, answer: first + second }
  } }
]

export function variation(name: string, used: Set<string>): Variant | undefined {
  const generator = generators.find(item => item.match.test(name))
  if (!generator) return
  const start = (crypto.getRandomValues(new Uint32Array(1))[0] ?? 0) % 272
  for (let i = 0; i < 272; i++) {
    const n = (start + i) % 272
    const result = generator.make(2 + Math.floor(n / 17), 2 + n % 17)
    if (!used.has(result.stem)) return { ...result, signature: result.stem }
  }
}
