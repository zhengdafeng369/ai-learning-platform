import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'
import { appendFile, readFileSync } from 'node:fs'
import type { TLSSocket } from 'node:tls'

const certFile = process.env.AIL_LOCAL_TLS_CERT
const keyFile = process.env.AIL_LOCAL_TLS_KEY
const https = certFile && keyFile ? { cert: readFileSync(certFile), key: readFileSync(keyFile) } : undefined

export default defineConfig({
  plugins: [vue(), {
    name: 'local-scan-session',
    configureServer(server) {
      // 先记录联调 HTML 是否到达 Mac，将网络请求和手机端脚本故障区分开。
      server.middlewares.use((req, res, next) => {
        if (req.url?.split('?', 1)[0] === '/scanner-iphone-check.html') {
          res.setHeader('Cache-Control', 'no-store')
          const device = /iPhone/.test(req.headers['user-agent'] ?? '') ? 'iphone' : 'other'
          appendFile('/tmp/ail-iphone-scan-numeric.log', JSON.stringify({ stage: 'html-request', device, at: new Date().toISOString(), run: new URL(req.url!, 'http://localhost').searchParams.get('run')?.slice(0, 20) }) + '\n',
            { mode: 0o600 }, () => {})
        }
        next()
      })
      server.middlewares.use('/__scan_observe_7162', (req, res) => {
        const url = new URL(req.url ?? '/', 'http://localhost')
        const keys = ['width', 'height', 'detected', 'focus', 'contrast', 'camera', 'stage', 'top', 'stable', 'run', 'session', 'seq']
        const fields = { at: new Date().toISOString(), ...Object.fromEntries(keys.map(key => [key, (url.searchParams.get(key) ?? '').slice(0, 35)])) }
        server.config.logger.info('SCAN-IPHONE ' + JSON.stringify(fields))
        appendFile('/tmp/ail-iphone-scan-numeric.log', JSON.stringify(fields) + '\n', { mode: 0o600 }, () => {})
        res.writeHead(204, { 'Cache-Control': 'no-store' }).end()
      })
    },
  }],

  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src')
    }
  },

  // 仅用于本地开发，生产入口单独代理 /api。
  server: {
    https,
    port: 5174,  // 管理端本地开发端口。
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',  // Java API 服务地址。
        // 保留手机实际访问的 Host，供后端正确判断同源请求。
        changeOrigin: false,
        ws: true,  // 代理练习批改事件的 WebSocket。
        configure(proxy) {
          // TLS 在 Vite 终止。仅转换与当前 HTTPS 入口完全相同的 Origin，保留跨域拒绝。
          proxy.on('proxyReq', (outgoing, incoming) => {
            outgoing.removeHeader('X-AiLearn-Upload-IP')
            if (incoming.socket.remoteAddress) outgoing.setHeader('X-AiLearn-Upload-IP', incoming.socket.remoteAddress)
            const host = incoming.headers.host
            if (https && (incoming.socket as TLSSocket).encrypted && host && incoming.headers.origin === `https://${host}`) {
              outgoing.setHeader('Origin', `http://${host}`)
            }
          })
        }
      }
    }
  }
})
