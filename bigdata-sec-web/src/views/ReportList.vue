<template>
  <div class="report-list">
    <div class="page-header">
      <h2 class="page-title">报告查看</h2>
    </div>

    <el-card shadow="hover" v-loading="loading">
      <el-table :data="reportStore.reports" stripe style="width: 100%">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="title" label="报告标题" min-width="220">
          <template #default="{ row }">
            <el-link type="primary" @click="$router.push(`/reports/${row.id}`)">{{ row.title }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="reportType" label="报告类型" width="110" />
        <el-table-column label="威胁等级" width="100">
          <template #default="{ row }">
            <el-tag :type="threatType(row.threatLevel)" size="small" effect="plain">
              {{ threatLabel(row.threatLevel) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="摘要" min-width="300" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="创建时间" width="170">
          <template #default="{ row }">
            {{ formatTime(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button text type="primary" size="small" @click="$router.push(`/reports/${row.id}`)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-empty v-if="!reportStore.loading && reportStore.reports.length === 0" description="暂无报告" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useReportStore } from '@/stores/report'
import { storeToRefs } from 'pinia'
import { THREAT_LEVEL_TYPES, THREAT_LEVEL_LABELS } from '@/types/report'

const reportStore = useReportStore()
const { loading } = storeToRefs(reportStore)

function threatType(level: string) {
  return THREAT_LEVEL_TYPES[level] || 'info'
}

function threatLabel(level: string) {
  return THREAT_LEVEL_LABELS[level] || level
}

function formatTime(t: string) {
  if (!t) return '-'
  return t.replace('T', ' ').substring(0, 19)
}

onMounted(() => {
  reportStore.fetchReports()
})
</script>

<style scoped>
.report-list {
  max-width: 1200px;
}
.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}
.page-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
  margin: 0;
}
</style>
