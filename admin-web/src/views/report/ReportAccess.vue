<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

const router = useRouter()
const input = ref('')
const error = ref('')
const accessCode = ref('')
const lastToken = ref(localStorage.getItem('report-share-last') || '')
const lastCode = ref(localStorage.getItem('report-share-code') || '')

const lastLink = computed(() => lastCode.value
  ? `/report/share?code=${lastCode.value}`
  : lastToken.value ? `/report/share?token=${lastToken.value}` : '')
const canSubmitCode = computed(() => accessCode.value.length === 6)

function onCodeInput(value: string) {
  accessCode.value = value.replace(/\D/g, '').slice(0, 6)
  error.value = ''
}

function openCode() {
  if (accessCode.value.length !== 6) {
    error.value = '请输入 6 位数字访问码'
    return
  }
  error.value = ''
  void router.push({ name: 'ReportShare', query: { code: accessCode.value } })
}

function extractToken(text: string): string {
  const value = text.trim()
  if (!value) return ''
  const match = value.match(/[?&]token=([^&#\s]+)/)
  if (match) return decodeURIComponent(match[1])
  if (/^[A-Za-z0-9._-]{20,}$/.test(value)) return value
  return ''
}

function open() {
  const token = extractToken(input.value)
  if (!token) {
    error.value = '请粘贴老师发来的完整链接'
    return
  }
  error.value = ''
  void router.push({ name: 'ReportShare', query: { token } })
}

function openLast() {
  if (lastLink.value) void router.push(lastLink.value)
}
</script>

<template>
  <main class="access-page">
    <div class="access-card">
      <header class="access-head">
        <span class="eyebrow">PARENT ACCESS · 只读</span>
        <h1>查看孩子的学习报告</h1>
        <p class="intro">老师发来的 6 位访问码或报告链接都可以直接打开，期间无需登录，也不会看到联系方式等隐私信息。</p>
      </header>

      <section class="access-block">
        <h2>输入访问码</h2>
        <div class="code-row">
          <el-input v-model="accessCode" maxlength="6" inputmode="numeric" class="code-input"
            placeholder="6 位数字" aria-label="6 位访问码" @input="onCodeInput" @keyup.enter="openCode" />
          <el-button type="primary" :disabled="!canSubmitCode" @click="openCode">查看报告</el-button>
        </div>
      </section>

      <div class="split"><span>或</span></div>

      <section class="access-block">
        <h2>粘贴报告链接</h2>
        <el-input v-model="input" type="textarea" :rows="2"
          placeholder="例如 http://.../report/share?token=..." @keyup.enter="open" />
        <el-button class="block-button" @click="open">用链接查看</el-button>
      </section>

      <p v-if="error" class="error">{{ error }}</p>

      <div v-if="lastLink" class="recent">
        <span>上次查看</span>
        <el-button link type="primary" @click="openLast">继续查看上次的报告</el-button>
      </div>

      <p class="note">报告只使用已完成批改的题目数据。访问码或链接失效时，请联系老师重新分享。</p>
    </div>
  </main>
</template>

<style scoped>
.access-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 32px 20px;
  background: #f4f7f9;
  background-image: radial-gradient(120% 120% at 50% 0%, #eaf3f5 0%, #f4f7f9 62%);
}
.access-card {
  width: min(520px, 100%);
  padding: 32px;
  background: #fff;
  border: 1px solid #e4ebf1;
  border-radius: 14px;
  box-shadow: 0 24px 60px -40px rgba(6, 40, 52, .55);
}
.access-head { padding-bottom: 20px; margin-bottom: 20px; border-bottom: 1px solid #e4ebf1; }
.eyebrow { font-size: 11px; font-weight: 800; letter-spacing: .18em; color: #0e7490; }
.access-head h1 { margin: 10px 0 8px; font-size: 23px; line-height: 1.3; color: #0b3540; }
.intro { margin: 0; font-size: 13px; line-height: 1.75; color: #64748b; }

.access-block h2 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 10px;
  font-size: 12.5px;
  font-weight: 700;
  letter-spacing: .06em;
  color: #64748b;
}
.access-block h2::before { content: ''; width: 3px; height: 12px; border-radius: 2px; background: #0e7490; opacity: .5; }

.code-row { display: flex; gap: 8px; }
.code-row :deep(.code-input) { flex: 1 1 auto; }
.access-card :deep(.code-input .el-input__inner) { font-size: 17px; font-weight: 600; letter-spacing: .32em; text-align: center; }
.code-row :deep(.el-button) { flex: 0 0 auto; }
.access-card :deep(.block-button) { width: 100%; margin-top: 10px; }

.split { display: flex; align-items: center; gap: 12px; margin: 18px 0; color: #94a3b8; font-size: 12px; }
.split::before, .split::after { content: ''; flex: 1 1 auto; height: 1px; background: #e4ebf1; }

.error { margin: 14px 0 0; font-size: 12.5px; color: #b42318; }
.recent { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding-top: 16px; border-top: 1px dashed #e4ebf1; color: #64748b; font-size: 12.5px; }
.note { margin: 18px 0 0; color: #94a3b8; font-size: 12px; line-height: 1.7; }

@media (max-width: 480px) {
  .access-card { padding: 24px 18px; }
  .code-row { flex-wrap: wrap; }
  .code-row :deep(.el-button) { width: 100%; margin-top: 8px; }
}
</style>
