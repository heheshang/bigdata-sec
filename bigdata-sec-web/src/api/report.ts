import client from './client'
import type { ReportVO } from '@/types/report'

export function listReports(taskId?: number) {
  const params: Record<string, any> = {}
  if (taskId !== undefined) params.taskId = taskId
  return client.get<ReportVO[]>('/reports', { params })
}

export function getReport(id: number) {
  return client.get<ReportVO>(`/reports/${id}`)
}
