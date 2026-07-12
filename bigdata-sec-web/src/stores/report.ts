import { defineStore } from 'pinia'
import { ref } from 'vue'
import { listReports, getReport } from '@/api/report'
import type { ReportVO } from '@/types/report'

export const useReportStore = defineStore('report', () => {
  const reports = ref<ReportVO[]>([])
  const currentReport = ref<ReportVO | null>(null)
  const loading = ref(false)

  async function fetchReports(taskId?: number) {
    loading.value = true
    try {
      const res = await listReports(taskId)
      reports.value = res.data
    } finally {
      loading.value = false
    }
  }

  async function fetchReport(id: number) {
    const res = await getReport(id)
    currentReport.value = res.data
    return res.data
  }

  return {
    reports,
    currentReport,
    loading,
    fetchReports,
    fetchReport
  }
})
