export interface RawResult {
  THREAT_SUMMARY?: string
  ATTACK_CHAIN?: string
  RISK_ASSESSMENT?: string
  AFFECTED_ASSETS?: string
  RECOMMENDATIONS?: string
}

export interface ReportVO {
  id: number
  taskExecutionId: number
  reportType: string
  title: string
  summary: string
  threatLevel: string
  evidencePath: string
  rawResult: RawResult
  createdAt: string
}

export const THREAT_LEVEL_TYPES: Record<string, 'info' | 'success' | 'warning' | 'danger'> = {
  HIGH: 'danger',
  MEDIUM: 'warning',
  LOW: 'info',
  CRITICAL: 'danger'
}

export const THREAT_LEVEL_LABELS: Record<string, string> = {
  CRITICAL: '严重',
  HIGH: '高危',
  MEDIUM: '中危',
  LOW: '低危'
}
