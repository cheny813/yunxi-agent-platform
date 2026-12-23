# yunxi 管理控制台（Vue 3）

平台控制面 UI：应用注册、第三方应用凭证管理、系统状态。技术栈 Vue 3 + Composition API + TypeScript + Vite + Element Plus。**前后端分离部署：本工程产物不进后端 jar，由独立静态服务器 / 反向代理托管。**

## 构建与部署

```powershell
# Windows：在模块目录执行，安装依赖 → 类型检查 → 构建 → 本地预览
powershell -File .\start-web.ps1   # http://localhost:5174/admin/
```

```bash
# Linux / macOS：前台运行，Ctrl+C 停止
./start-web.sh             # http://localhost:5174/admin/
./start-web.sh 5175        # 指定端口
```

产物在 `yunxi-admin-web/dist/`（Vite `base=/admin/`）。部署：静态服务器 / 反向代理托管该目录（保持 `/admin/` 路径前缀），并把 `/v1`、`/actuator` 同源反代到后端（默认 `http://localhost:40001`）。后端不托管本控制台页面，也不放行 `/admin/**`。

Nginx 最小示例（把 `alias` 路径换成实际产物目录；HTTPS/TLS 按实际环境补）：

```nginx
# 平台后端；管理 API 与健康检查必须反代到同一个后端
upstream yunxi_backend {
    server 127.0.0.1:40001;
}

server {
    listen 80;               # 生产环境挂 TLS 时改成 443 + ssl，或由前置负载均衡终结
    server_name admin.example.com;

    # Vite base=/admin/，裸路径补斜杠，避免页面里的相对资源路径错乱
    location = /admin {
        return 301 /admin/;
    }

    # 静态产物：dist/ 内容直接映射到 /admin/；alias 末尾的 / 不能少
    location /admin/ {
        alias /opt/yunxi/yunxi-admin-web/dist/;
        # 深链刷新（如 /admin/audit）回退到 index.html，交给前端路由
        try_files $uri $uri/ /admin/index.html;
    }

    # 管理 API 与健康检查和页面同源；浏览器只带自己的 Authorization
    location ~ ^/(v1|actuator)/ {
        proxy_pass http://yunxi_backend;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        # 透传浏览器 Basic/JWT 头；不注入固定 Basic，空值由 nginx 自动省略
        proxy_set_header Authorization $http_authorization;
        # 慢查询与流式响应留足超时
        proxy_read_timeout 300s;
    }
}
```

`alias` 末尾的 `/` 必须保留；浏览器只带自己的 `Authorization`，代理不注入 Basic。

开发模式（API 代理到后端 40001）：

```powershell
npm --prefix yunxi-admin-web install
npm --prefix yunxi-admin-web run dev   # http://localhost:5174/admin/
```

`npm run dev` 与 `npm run preview` 均在 `vite.config.ts` 固定为 `5174` 且启用 `strictPort`；
营养师 BFF 固定 `5173`，两者不会互相抢占。`start-web.ps1` / `start-web.sh` 只是把安装、构建、
预览串起来的薄封装，端口参数仍可覆盖默认值。两个启动脚本会先调用 `scripts/free-frontend-port.*`
检查目标端口：占用进程可识别为本仓管理端时自动停止，否则报错退出，不会误杀无关服务。

`start-web.ps1` 与 `npm run dev` 的代理都只转发浏览器提交的 `Authorization`，不再注入固定 Basic；
生产部署时由同源反向代理把 `/v1`、`/actuator` 转发到后端并保持 HTTPS。

## 认证与边界

- 静态页面资源（`/admin/**`）放行给浏览器加载；**所有数据经 `/v1/admin/**` 认证 API**，管理员角色校验在服务端，页面隐藏按钮不是防线。
- 租户是一等控制面实体：租户页提供新增、停用、退役与恢复；应用管理中的 `tenantId` 只是引用，必须先登记租户才能注册应用。
- 自定义 Agent 在工作区配置页提供 IDE 式 YAML 编辑与发布 / 回滚；agentId 固定为 `custom.<tenantId>.<localName>`，只有 `PUBLISHED` 进入运行时装配，发布与回滚均经共享安全门禁校验。
- 页面提供登录 / 退出入口：用户名 + 口令以 HTTP Basic 提交，凭据保存在当前标签页的 `sessionStorage`，刷新保留登录态，关闭标签页或退出即失效，不写 `localStorage`。
- 本地开发默认管理员账号为 `admin`，口令为 `yunxi-dev-pass`（由 `start-yunxi.ps1` 注入，作为首启播种种子写入数据库；库中已有凭证后该配置不再参与认证）。口令可在「账号安全」页在线修改，修改后立即生效；忘记口令时设 `YUNXI_SECURITY_RESET_ADMIN_CREDENTIAL=true` 重启覆盖库中凭证。该口令只用于本地体验，生产必须替换并通过 HTTPS 访问。
- 「用户管理」页支持添加、停用/启用、删除账号并按菜单权限码与租户白名单授权；所有账号初始为全权限，可按需回收。菜单权限与侧边栏一一对应，在树形下拉中按一级分组 / 二级菜单勾选，勾选一级分组自动全选其下菜单，支持搜索过滤；全权限（`*`）单独勾选且与逐项授权互斥。菜单隐藏仅是体验，后端按租户白名单强制校验数据权限（越权返回 403）。
- JWT 模式下若 `identity.admin-users` 为空，管理面完全不可达（fail-closed）——这是设计，不是故障。

## 页面

| 页面 | 路由 | 对应 API |
|---|---|---|
| 应用管理 | `/admin/applications` | `PUT/GET /v1/admin/applications`、`PATCH /{appId}/status` |
| 凭证管理 | `/admin/applications/:appId/credentials` | `POST /v1/admin/application-credentials` 及 rotate/revoke/list |
| 租户管理 | `/admin/tenants` | `GET/POST /v1/admin/tenants`、`PATCH /{tenantId}/status`、已分配 Agent |
| 渠道身份绑定 | `/admin/identity-links` | `GET/PUT/DELETE /v1/admin/identity-links` |
| 工作区配置 | `/admin/workspace-config` | 技能 / 规则 / MCP / 自定义 Agent 管理端 |
| 管理审计 | `/admin/audit` | `GET /v1/admin/audit`（tenantId 必填） |
| 轨迹查询 | `/admin/traces` | `GET /v1/admin/traces`（tenantId 必填） |
| 运行指标 | `/admin/metrics` | `GET /v1/admin/metrics` |
| 系统状态 | `/admin/system` | `/actuator/health` 及平台聚合状态 |

审计、轨迹与渠道身份绑定会把已注册应用里的租户作为默认查询上下文；列表为空表示平台当前确实没有对应记录，不自动伪造数据。

**secret 处理**：创建 / 轮换响应中的 `plaintext` 只在对话框展示一次，点击"我已保存"后从前端状态清除；前端不缓存、不写日志、不发送到任何第三方。忘记 secret 时走轮换（GRACE 窗口不中断服务），见 `docs/guide/20-third-party-integration.md`。

## 组件边界

- `src/api/`：HTTP 客户端与类型契约（`types.ts` / `client.ts`）。
- `src/composables/`：每个分区一个 composable，持有请求生命周期（loading / error）与数据，对外暴露只读状态 + 动作；页面组件只消费契约。
- `src/views/`：页面根组件，负责组合与用户交互，不做跨页状态共享。
- 列表筛选 / 排序用 `computed` 派生，`v-for` 使用稳定 `:key`；凭证明文对话框用 `v-if` 以便每次重置。
