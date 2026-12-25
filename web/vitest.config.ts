import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [vue()],
  test: {
    // 组件测试需要 DOM 环境，测试文件统一使用 .spec.ts 后缀。
    environment: 'jsdom',
    include: ['src/**/*.spec.ts'],
  },
})
