import { resolve } from 'path';
import { defineConfig } from 'vite';

// 云曦营养师前端构建配置。
// dev 时 Vite 只服务页面与模块转译；/api、/v1、/js、/bff 代理到 Java BFF（localhost:8081），
// 由 BFF 注入平台凭证与终端用户断言并透传 SSE。生产同源入口由部署环境提供。
//
// 公共层：PageAgentSDK 透传层来自平台仓的 agent-web-sdk（单一源，勿在产品中拷贝）。
// 产品侧 src/entry.js 通过相对 import 引用 ../agent-web-sdk/src/page-agent-sdk.js，
// 经 fs.allow 授权跨目录读取，dev/build 均指向同一份源文件，避免拷贝漂移。

export default defineConfig({
  root: '.',
  resolve: {
    // 数组形式 + 正则精确匹配：避免 '@a2ui/web_core' 前缀先命中把子路径拼错。
    alias: [
      // 公共前端 SDK 层（单一源：yunxi-agent-platform/agent-web-sdk）
      // dev 与 build 均经此 alias 解析，避免跨 root 被 Rollup 拒绝
      { find: '@web-sdk', replacement: resolve(__dirname, '../agent-web-sdk/src') },
      // SDK 源码共享层的第三方依赖由本产品（消费方）安装：SDK 文件位于兄弟目录，
      // Node 解析从该文件位置向上找不到产品侧 node_modules，故显式指向包入口文件。
      // 子路径按包 exports 映射到实际文件（alias 不读取 exports，须写精确路径）。
      { find: /^@a2ui\/web_core$/, replacement: resolve(__dirname, 'node_modules/@a2ui/web_core/src/index.js') },
      { find: /^@a2ui\/web_core\/catalogs\/basic\/v1$/, replacement: resolve(__dirname, 'node_modules/@a2ui/web_core/src/catalogs/basic/v1/index.js') },
      // @macroui/a2ui：SDK 源码共享层的另一第三方依赖，同样由本产品安装
      { find: /^@macroui\/a2ui$/, replacement: resolve(__dirname, 'node_modules/@macroui/a2ui/dist/a2ui.mjs') },
      { find: /^@macroui\/a2ui\/css$/, replacement: resolve(__dirname, 'node_modules/@macroui/a2ui/dist/a2ui.css') },
    ],
  },
  server: {
    fs: {
      // 允许 Vite 服务兄弟目录的 agent-web-sdk 共享源
      allow: [resolve(__dirname, '..')],
    },
    // Java BFF 负责凭证注入、SSE 透传与会话目录；Vite 只做前端开发服务器
    proxy: {
      '/api': { target: 'http://localhost:8081', changeOrigin: true },
      '/v1': { target: 'http://localhost:8081', changeOrigin: true },
      '/js': { target: 'http://localhost:8081', changeOrigin: true },
      '/bff': { target: 'http://localhost:8081', changeOrigin: true },
    },
  },
  build: {
    rollupOptions: {
      input: {
        main: resolve(__dirname, 'index.html'),
        'recipe-make': resolve(__dirname, 'pages/recipe-make.html'),
      },
    },
  },
});
