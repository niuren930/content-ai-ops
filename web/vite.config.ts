import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    // 开发环境将前端 /api 请求代理到本地 Spring Boot 服务，保持同源调用。
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})

