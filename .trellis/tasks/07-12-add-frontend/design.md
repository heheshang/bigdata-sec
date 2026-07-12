# 前端项目设计文档

## 架构总览

```
┌─────────────────────────────────────────────┐
│              bigdata-sec-web/                 │
│  ┌─────────────────────────────────────────┐ │
│  │  Vue 3 + TypeScript + Vite              │ │
│  │                                         │ │
│  │  ┌──────┐ ┌──────┐ ┌──────┐            │ │
│  │  │Router│ │Pinia │ │Axios │            │ │
│  │  └──┬───┘ └──┬───┘ └──┬───┘            │ │
│  │     │        │        │                 │ │
│  │  ┌──▼────────▼────────▼──────┐          │ │
│  │  │      Pages                │          │ │
│  │  │  Dashboard / Tasks /      │          │ │
│  │  │  TaskDetail / Reports /   │          │ │
│  │  │  ReportDetail             │          │ │
│  │  └───────────────────────────┘          │ │
│  └─────────────────────────────────────────┘ │
│                    │ Vite proxy               │
│                    ▼                          │
│          (:8080) Spring Boot API              │
└─────────────────────────────────────────────┘
```

## 目录结构

```
bigdata-sec-web/
├── index.html
├── vite.config.ts            # Vite 配置 + proxy 到 :8080
├── tsconfig.json
├── package.json
├── pnpm-lock.yaml
├── Dockerfile                # Nginx 静态文件服务
├── src/
│   ├── main.ts               # 入口
│   ├── App.vue               # 根组件 (布局: 侧栏 + 顶栏 + 内容区)
│   ├── router/
│   │   └── index.ts          # Vue Router 路由配置
│   ├── stores/
│   │   ├── task.ts           # Pinia: 任务状态
│   │   └── report.ts         # Pinia: 报告状态
│   ├── api/
│   │   ├── client.ts         # Axios 实例 + 拦截器
│   │   ├── task.ts           # 任务 API
│   │   └── report.ts         # 报告 API
│   ├── types/
│   │   ├── task.ts           # 任务类型
│   │   └── report.ts         # 报告类型
│   ├── views/
│   │   ├── Dashboard.vue     # 仪表盘
│   │   ├── TaskList.vue      # 任务列表 + 创建
│   │   ├── TaskDetail.vue    # 任务详情
│   │   ├── ReportList.vue    # 报告列表
│   │   └── ReportDetail.vue  # 报告详情
│   ├── components/
│   │   ├── AppLayout.vue     # 布局组件
│   │   ├── StatCard.vue      # 统计卡片
│   │   ├── TaskStatusTag.vue # 状态标签
│   │   └── TaskCreateForm.vue# 创建任务表单
│   └── styles/
│       └── global.css        # 全局样式
```

## 路由设计

| 路径 | 组件 | 说明 |
|------|------|------|
| `/` | Dashboard | 默认首页 |
| `/tasks` | TaskList | 任务列表 |
| `/tasks/:id` | TaskDetail | 任务详情 |
| `/reports` | ReportList | 报告列表 |
| `/reports/:id` | ReportDetail | 报告详情 |

## 数据流

```
页面 → Pinia Store → API 层 (Axios) → Vite Proxy → Spring Boot :8080
                                                                    ↓
                                                                  PostgreSQL
```

- Pinia Store 管理前端状态，调用 API 层获取数据
- API 层统一处理请求/响应格式和错误
- Vite proxy 将 `/api` 前缀请求转发到 `http://localhost:8080`

## 关键 API 调用

### 任务
- `GET /api/v1/tasks?page=&size=` → 列表 (分页)
- `GET /api/v1/tasks/{id}` → 详情
- `POST /api/v1/tasks` (body + Idempotency-Key header) → 创建
- `POST /api/v1/tasks/{id}/start` → 启动
- `POST /api/v1/tasks/{id}/cancel` → 取消
- `POST /api/v1/tasks/{id}/review?action=approve|dismiss` → 审核

### 报告
- `GET /api/v1/reports?taskId=` → 列表
- `GET /api/v1/reports/{id}` → 详情

## 组件分工

- **AppLayout.vue**: Element Plus Container 布局 (侧栏 el-menu + 顶栏 + el-main)
- **StatCard.vue**: 展示数字统计 (总数/运行中/成功/失败)
- **TaskStatusTag.vue**: 根据状态显示不同颜色的 el-tag
- **TaskCreateForm.vue**: 表单元件，el-form + el-select + el-input + el-button

## Docker 集成

在 `docker/docker-compose.yml` 中添加 `web` 服务：

```
web:
  build:
    context: ../bigdata-sec-web
    dockerfile: Dockerfile
  container_name: bigdata-sec-web
  ports:
    - "80:80"
  depends_on:
    - api
```

生产环境用 Nginx 容器提供静态文件，反向代理 `/api` 到 `api:8080`。

## 安全性注意

- 当前后端无认证，前端暂不实现登录
- Idempotency-Key 头在创建任务时由前端生成 UUID
- 未来加认证时可加 Axios 拦截器注入 token
