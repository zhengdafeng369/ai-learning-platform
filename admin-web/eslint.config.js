import tseslint from 'typescript-eslint'
import vueParser from 'vue-eslint-parser'
import unusedImports from 'eslint-plugin-unused-imports'

/**
 * ESLint 配置（flat config）。
 *
 * 设计原则：只启用「未使用 import」这一条可自动修复的规则，不引入任何代码风格规则。
 * 原因：本项目此前没有 ESLint，若开启 recommended 风格规则会在一次 --fix 中改动大量无关代码，
 * 让 diff 无法 review。需要追加规则时请单独提交，并先确认影响范围。
 *
 * 解析器分工：.vue 交给 vue-eslint-parser，其 `<script>` 块再交给 TypeScript 解析器；
 * .ts 直接用 TypeScript 解析器。两者分别声明，避免解析器相互覆盖导致 .vue 解析失败。
 */
export default [
  {
    ignores: [
      'dist/**',
      'coverage/**',
      'node_modules/**',
      'components.d.ts',
      'auto-imports.d.ts',
      'vite.config.ts'
    ]
  },
  {
    files: ['**/*.vue'],
    languageOptions: {
      parser: vueParser,
      parserOptions: {
        parser: tseslint.parser,
        ecmaVersion: 'latest',
        sourceType: 'module'
      }
    },
    plugins: { 'unused-imports': unusedImports },
    rules: {
      'unused-imports/no-unused-imports': 'error'
    }
  },
  {
    files: ['**/*.{ts,mts,cts}'],
    languageOptions: {
      parser: tseslint.parser,
      parserOptions: {
        ecmaVersion: 'latest',
        sourceType: 'module'
      }
    },
    plugins: { 'unused-imports': unusedImports },
    rules: {
      'unused-imports/no-unused-imports': 'error'
    }
  }
]
