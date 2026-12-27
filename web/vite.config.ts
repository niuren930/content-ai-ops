import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    // 开发与预览环境共用同源代理；默认 http://localhost:8080，隔离验收通过 CONTENT_AI_OPS_DEV_API_TARGET 覆盖为本机临时 API 地址。
    proxy: {
      '/api': process.env.CONTENT_AI_OPS_DEV_API_TARGET ?? 'http://localhost:8080',
    },
  },
})

