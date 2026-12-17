import { createApp } from 'vue'
import App from './App.vue'
import './style.css'

const app = createApp(App)
// API 层已向用户展示失败原因。保留开发控制台堆栈方便定位。
app.config.errorHandler = (error) => console.error(error)
app.mount('#app')
