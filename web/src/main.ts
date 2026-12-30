import { createApp } from 'vue'
import App from './App.vue'
import { createWorkspaceRouter } from './router'
import './style.css'

// 将根组件挂载到 index.html 中的 #app 容器。
const router = createWorkspaceRouter()
const app = createApp(App).use(router)
void router.isReady().then(() => app.mount('#app'))
