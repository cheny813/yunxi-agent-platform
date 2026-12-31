import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/theme.css'
import App from './App.vue'
import { router } from './router'
import { initAdminTelemetry } from './monitoring/telemetry'

const app = createApp(App)
initAdminTelemetry(app)
app.use(ElementPlus, { locale: zhCn }).use(router).mount('#app')
