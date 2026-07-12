# 实施计划

## 前置检查

- [ ] 确认后端 API 在 `:8080` 正常运行
- [ ] 确认 Node.js 18+ 可用 (`node -v`)
- [ ] 确认 pnpm 已安装 (`pnpm -v`)

## 执行清单

### 1. 初始化项目

1. 在根目录创建 `bigdata-sec-web/`
2. `pnpm create vite . --template vue-ts`
3. 安装依赖：
   - `pnpm add vue-router pinia axios element-plus @element-plus/icons-vue`
4. 配置 `vite.config.ts` proxy

### 2. 基础框架搭建

1. `src/types/` — TaskVO, CreateTaskRequest, ReportVO 等 TypeScript 类型定义
2. `src/api/` — Axios 实例 + 任务/报告 API 封装
3. `src/router/` — Vue Router 路由配置
4. `src/stores/` — Pinia store (task, report)
5. `src/components/AppLayout.vue` — Element Plus Container 布局
6. `src/App.vue` — 挂载路由和布局
7. `src/main.ts` — 注册 Element Plus, Router, Pinia
8. `src/styles/global.css` — 全局样式

### 3. 任务管理功能

1. `src/types/task.ts` — TaskVO, CreateTaskRequest, TaskStatus 枚举
2. `src/api/task.ts` — 任务 CRUD API
3. `src/stores/task.ts` — 任务状态管理
4. `src/components/TaskStatusTag.vue` — 状态标签
5. `src/components/TaskCreateForm.vue` — 创建任务弹窗/抽屉
6. `src/views/TaskList.vue` — 任务列表页
7. `src/views/TaskDetail.vue` — 任务详情页

### 4. 报告功能

1. `src/types/report.ts` — ReportVO 类型
2. `src/api/report.ts` — 报告 API
3. `src/stores/report.ts` — 报告状态管理
4. `src/views/ReportList.vue` — 报告列表页
5. `src/views/ReportDetail.vue` — 报告详情页

### 5. 仪表盘

1. `src/components/StatCard.vue` — 统计卡片组件
2. `src/views/Dashboard.vue` — 仪表盘页面

### 6. Docker 部署

1. 编写 `Dockerfile` (Nginx + 静态文件)
2. 编写 Nginx 配置 (gzip, /api 反向代理)
3. 更新 `docker/docker-compose.yml` 添加 web 服务

## 验证命令

```bash
# 开发
cd bigdata-sec-web && pnpm dev

# 类型检查
cd bigdata-sec-web && pnpm vue-tsc --noEmit

# 构建
cd bigdata-sec-web && pnpm build

# Docker
docker compose -f docker/docker-compose.yml up -d web
```

## 风险点

- Idempotency-Key: 每次创建任务需生成 UUID
- 任务状态中文映射：需前端理解后端状态枚举
- 报告 JSONB 字段结构需前端适配渲染
