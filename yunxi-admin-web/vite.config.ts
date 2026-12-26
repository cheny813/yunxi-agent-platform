import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const BACKEND_HOST = process.env.BACKEND_HOST || 'localhost'
const BACKEND_PORT = process.env.BACKEND_PORT || '40001'
const BACKEND_URL = process.env.YUNXI_BACKEND_URL || `http://${BACKEND_HOST}:${BACKEND_PORT}`
// 管理端凭证由浏览器登录态提供；代理只转发 Authorization，不注入固定 Basic。
const PROXY = {
  '/v1': { target: BACKEND_URL, changeOrigin: true },
  '/api': { target: BACKEND_URL, changeOrigin: true },
  '/actuator': { target: BACKEND_URL, changeOrigin: true },
}

export default defineConfig({
  plugins: [vue()],
  base: '/admin/',
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  // 管理端固定 5174，避免与营养师前端的 5173/5180 冲突；strictPort 防止静默跳端口。
  server: { port: 5174, strictPort: true, proxy: PROXY },
  preview: { port: 5174, strictPort: true, proxy: PROXY },
})
