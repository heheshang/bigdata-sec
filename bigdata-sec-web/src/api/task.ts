import client from './client'
import type { TaskVO, CreateTaskRequest, PageResponse } from '@/types/task'

export function listTasks(page: number = 0, size: number = 20, status?: string, taskType?: string) {
  const params: Record<string, any> = { page, size }
  if (status) params.status = status
  if (taskType) params.taskType = taskType
  return client.get<PageResponse<TaskVO>>('/tasks', { params })
}

export function getTask(id: number) {
  return client.get<TaskVO>(`/tasks/${id}`)
}

export function createTask(request: CreateTaskRequest) {
  const idempotencyKey = crypto.randomUUID()
  return client.post<TaskVO>('/tasks', request, {
    headers: { 'Idempotency-Key': idempotencyKey }
  })
}

export function startTask(id: number) {
  return client.post<TaskVO>(`/tasks/${id}/start`)
}

export function cancelTask(id: number) {
  return client.post<TaskVO>(`/tasks/${id}/cancel`)
}

export function reviewTask(id: number, action: 'approve' | 'dismiss') {
  return client.post<TaskVO>(`/tasks/${id}/review`, null, {
    params: { action }
  })
}
