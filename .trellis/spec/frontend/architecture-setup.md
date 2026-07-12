# Frontend Architecture & Setup

## Project Structure

```
bigdata-sec-web/
├── index.html
├── vite.config.ts
├── tsconfig.json
├── Dockerfile
├── nginx.conf
├── src/
│   ├── main.ts                 # Entry: register Pinia, Router, Element Plus
│   ├── App.vue                 # Root: renders <router-view>
│   ├── router/index.ts         # 5 routes: /, /tasks, /tasks/:id, /reports, /reports/:id
│   ├── stores/
│   │   ├── task.ts             # Task state + pagination + fetch-all helper
│   │   └── report.ts           # Report state
│   ├── api/
│   │   ├── client.ts           # Axios instance with error interceptor
│   │   ├── task.ts             # Task CRUD functions
│   │   └── report.ts           # Report functions
│   ├── types/
│   │   ├── task.ts             # TaskVO, TaskExecution, CreateTaskRequest
│   │   └── report.ts           # ReportVO, RawResult
│   ├── views/
│   │   ├── Dashboard.vue
│   │   ├── TaskList.vue
│   │   ├── TaskDetail.vue
│   │   ├── ReportList.vue
│   │   └── ReportDetail.vue
│   ├── components/
│   │   ├── AppLayout.vue       # Sidebar + header + content (el-container)
│   │   ├── StatCard.vue        # Metric card with icon/color
│   │   ├── TaskStatusTag.vue   # Colored status tag with Chinese label
│   │   └── TaskCreateForm.vue  # Dialog form
│   └── styles/global.css
```

## Cross-Layer Contracts

### TaskVO (from Java backend)

The listing API (`GET /api/v1/tasks`) returns a **flat** TaskVO with only 5 fields. The `executions` array is **NOT** included — use `status` directly.

```typescript
interface TaskVO {
  id: number
  taskName: string
  taskType: TaskType
  status: TaskStatus              // top-level, always present in listing
  createdAt: string
  // The following fields MAY be present in detail responses but are absent in listings:
  params?: Record<string, unknown> | string  // stored as JSONB string, returned as parsed object
  enabled?: boolean
  createdBy?: string
  updatedAt?: string
  executions?: TaskExecution[]    // not populated by current backend
}
```

Status resolution helper — always use this instead of reading `executions` directly:

```typescript
// src/types/task.ts
export function resolveStatus(row: TaskVO): TaskStatus {
  const execs = row.executions
  if (execs && execs.length > 0) {
    return execs[execs.length - 1].status
  }
  return row.status || 'PENDING'
}
```

### CreateTaskRequest (sent to Java backend)

The `params` field is a **JSON string** (not an object). The backend stores it as JSONB via `?::jsonb` cast.

```typescript
interface CreateTaskRequest {
  taskName: string
  taskType: TaskType
  /** JSON string — will be cast to JSONB on the backend */
  params?: string
}
```

### TaskType — extendable, sync with backend `resolveIndexName`

The backend now supports **all index types** via `"sec-" + taskType + "-*"` pattern. Add new types to the frontend union and `TASK_TYPE_LABELS` map whenever new index types are needed.

```typescript
// src/types/task.ts — always keep in sync with backend
export type TaskType = 'host' | 'network' | 'app' | 'audit' | 'firewall' | 'dns'
```

### Page Response (from Java backend)

```typescript
interface PageResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  size: number
  number: number
  first: boolean
  last: boolean
}
```

### ReportVO (from Java backend)

```typescript
interface ReportVO {
  id: number
  taskExecutionId: number
  reportType: string
  title: string
  summary: string
  threatLevel: string
  evidencePath: string
  rawResult: RawResult | null
  createdAt: string
}
```

### Task Status Mapping

| Status | Chinese Label | el-tag Type |
|--------|---------------|-------------|
| PENDING | 待执行 | info |
| QUEUED | 排队中 | info |
| RUNNING | 运行中 | warning |
| AI_PENDING | AI研判中 | warning |
| PENDING_MANUAL_REVIEW | 待人工审核 | danger |
| SUCCESS | 成功 | success |
| FAILED | 失败 | danger |
| CANCELLED | 已取消 | info |

## Convention: API Layer

- Each API module exports async functions, not classes
- Axios client handles base URL via Vite proxy
- Error interceptor logs and re-throws
- Idempotency-Key: generated via `crypto.randomUUID()` for each task creation POST

```typescript
// src/api/task.ts
import client from './client'

export function listTasks(page: number, size: number, params?: Record<string, unknown>) {
  return client.get<PageResponse<TaskVO>>('/api/v1/tasks', { params: { page, size, ...params } })
}

export function createTask(data: CreateTaskRequest) {
  return client.post<TaskVO>('/api/v1/tasks', data, {
    headers: { 'Idempotency-Key': crypto.randomUUID() }
  })
}
```

## Convention: Pinia Stores

- Use `defineStore` with composition API pattern
- Export `storeToRefs` for reactive destructuring in components
- Keep API calls in the store, not in components

```typescript
// src/stores/task.ts
export const useTaskStore = defineStore('task', () => {
  const tasks = ref<TaskVO[]>([])
  const loading = ref(false)

  async function fetchTasks(page = 0, size = 20) {
    loading.value = true
    try {
      const res = await taskApi.listTasks(page, size)
      tasks.value = res.data.content
    } finally {
      loading.value = false
    }
  }

  return { tasks, loading, fetchTasks }
})
```

## Convention: Element Plus Usage

- Use `el-container` + `el-aside` + `el-header` + `el-main` for layout
- Use `el-menu` with `el-menu-item` for sidebar navigation
- Use `el-tag` with type mapping for status display
- Use `el-table` + `el-pagination` for data lists
- Use `el-dialog` + `el-form` for creation forms
- Use `el-descriptions` for detail display

## Convention: Vite Proxy

```typescript
// vite.config.ts
server: {
  proxy: {
    '/api': {
      target: 'http://localhost:8080',
      changeOrigin: true,
    }
  }
}
```

## Docker Deployment

- Dockerfile: multi-stage, `node:18-alpine` build → `nginx:alpine` serve
- nginx.conf: gzip, `/api` reverse proxy to `api:8080`, SPA fallback (`try_files $uri $uri/ /index.html`)
- 30-day static asset cache for hashed files
- Added as `web` service under `dev` profile in docker-compose.yml

## Do NOT

- Do NOT use `as any` type assertions — always narrow the type union
- Do NOT use dynamic `import()` inside component handlers — use static imports at top
- Do NOT use non-reactive destructuring from Pinia stores — use `storeToRefs()`
- Do NOT use raw `loading` state from store without `storeToRefs()` — it won't be reactive
