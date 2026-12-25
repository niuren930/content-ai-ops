import { createApp, ref } from 'vue'
import './style.css'

const App = {
  setup() {
    const apiStatus = ref('未检查')

    async function checkApi() {
      apiStatus.value = '检查中'
      try {
        const response = await fetch('/api/v1/health')
        const body = await response.json()
        apiStatus.value = `${body.service} · ${body.status}`
      } catch {
        apiStatus.value = 'API 未连接'
      }
    }

    return { apiStatus, checkApi }
  },
  template: `
    <main class="shell">
      <section class="hero">
        <p class="eyebrow">CONTENT AI OPS · D0</p>
        <h1>内容资产 AI 运营平台</h1>
        <p class="lede">从内容登记、授权、版本到 AI 生成和受控发布，建立可追踪的内容运营基础。</p>
        <button @click="checkApi">检查 API</button>
        <span class="status">{{ apiStatus }}</span>
      </section>
      <section class="cards">
        <article><strong>资产</strong><span>版本、来源和许可</span></article>
        <article><strong>运营</strong><span>计划、缺口和发布</span></article>
        <article><strong>AI</strong><span>证据驱动的内容生成</span></article>
      </section>
    </main>
  `,
}

createApp(App).mount('#app')

