// src/main.ts
import { createApp } from 'vue'
import App from './App.vue'
import pinia from './stores'
import router from './router'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/tables.css'
import './styles/workspace.css'
import './styles/mobile.css'

const app = createApp(App)
app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

app.mount('#app')

if (import.meta.env.PROD && 'serviceWorker' in navigator && window.isSecureContext) {
  // 只提供离线提示。教务数据、认证请求和扫描件都走网络，不存入离线缓存。
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/app-worker.js').catch(error => console.warn('应用安装支持初始化失败', error))
  }, { once: true })
}
