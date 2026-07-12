export type TaskType = 'host' | 'network' | 'app' | 'audit' | 'firewall' | 'dns'

export type TaskStatus =
  | 'PENDING'
  | 'QUEUED'
  | 'RUNNING'
  | 'AI_PENDING'
  | 'PENDING_MANUAL_REVIEW'
  | 'SUCCESS'
  | 'FAILED'
  | 'CANCELLED'

export interface TaskExecution {
  id: number
  status: TaskStatus
  pipelineId: string
  errorMessage: string | null
  startedAt: string | null
  finishedAt: string | null
  createdAt: string
}

export interface TaskVO {
  id: number
  taskName: string
  taskType: TaskType
  status: TaskStatus
  params?: Record<string, any>
  enabled?: boolean
  createdBy?: string
  createdAt: string
  updatedAt?: string
  executions?: TaskExecution[]
}

export interface CreateTaskRequest {
  taskName: string
  taskType: TaskType
  params?: string
}

export interface PageResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  number: number
  size: number
  first: boolean
  last: boolean
}

export const TASK_STATUS_LABELS: Record<TaskStatus, string> = {
  PENDING: '待执行',
  QUEUED: '排队中',
  RUNNING: '运行中',
  AI_PENDING: 'AI研判中',
  PENDING_MANUAL_REVIEW: '待人工审核',
  SUCCESS: '成功',
  FAILED: '失败',
  CANCELLED: '已取消'
}

export const TASK_STATUS_TYPES: Record<TaskStatus, 'info' | 'success' | 'warning' | 'danger'> = {
  PENDING: 'info',
  QUEUED: 'info',
  RUNNING: 'warning',
  AI_PENDING: 'warning',
  PENDING_MANUAL_REVIEW: 'danger',
  SUCCESS: 'success',
  FAILED: 'danger',
  CANCELLED: 'info'
}

export const TASK_TYPE_LABELS: Record<TaskType, string> = {
  host: '主机安全',
  network: '网络安全',
  app: '应用安全',
  audit: '审计安全',
  firewall: '防火墙',
  dns: 'DNS'
}

export function resolveStatus(row: TaskVO): TaskStatus {
  const execs = row.executions
  if (execs && execs.length > 0) {
    return execs[execs.length - 1].status
  }
  return row.status || 'PENDING'
}
