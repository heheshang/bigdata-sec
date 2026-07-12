<template>
  <div class="report-detail">
    <div class="page-header">
      <el-button text @click="$router.back()">
        <el-icon><ArrowLeft /></el-icon>
        返回
      </el-button>
      <h2 class="page-title">报告详情</h2>
    </div>

    <div v-loading="loading">
      <el-card shadow="hover" class="section-card" v-if="report">
        <template #header>报告信息</template>
        <el-descriptions :column="2" border>
          <el-descriptions-item label="报告 ID">{{ report.id }}</el-descriptions-item>
          <el-descriptions-item label="报告标题">{{ report.title }}</el-descriptions-item>
          <el-descriptions-item label="报告类型">{{ report.reportType }}</el-descriptions-item>
          <el-descriptions-item label="威胁等级">
            <el-tag :type="threatType" effect="plain">
              {{ threatLabel }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="执行 ID">{{ report.taskExecutionId }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(report.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="摘要" :span="2">{{ report.summary || '无' }}</el-descriptions-item>
          <el-descriptions-item label="证据路径" :span="2">{{ report.evidencePath || '无' }}</el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card shadow="hover" class="section-card" v-if="report?.rawResult">
        <template #header>详细分析</template>
        <div class="raw-sections">
          <div v-if="report.rawResult.THREAT_SUMMARY" class="raw-section">
            <h3 class="section-title">
              <el-icon><WarningFilled /></el-icon>
              威胁摘要
            </h3>
            <div class="section-body">{{ report.rawResult.THREAT_SUMMARY }}</div>
          </div>

          <div v-if="report.rawResult.ATTACK_CHAIN" class="raw-section">
            <h3 class="section-title">
              <el-icon><Connection /></el-icon>
              攻击链分析
            </h3>
            <div class="section-body">{{ report.rawResult.ATTACK_CHAIN }}</div>
          </div>

          <div v-if="report.rawResult.RISK_ASSESSMENT" class="raw-section">
            <h3 class="section-title">
              <el-icon><TrendCharts /></el-icon>
              风险评估
            </h3>
            <div class="section-body">{{ report.rawResult.RISK_ASSESSMENT }}</div>
          </div>

          <div v-if="report.rawResult.AFFECTED_ASSETS" class="raw-section">
            <h3 class="section-title">
              <el-icon><Monitor /></el-icon>
              受影响资产
            </h3>
            <div class="section-body">{{ report.rawResult.AFFECTED_ASSETS }}</div>
          </div>

          <div v-if="report.rawResult.RECOMMENDATIONS" class="raw-section">
            <h3 class="section-title">
              <el-icon><Document /></el-icon>
              处置建议
            </h3>
            <div class="section-body">{{ report.rawResult.RECOMMENDATIONS }}</div>
          </div>
        </div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowLeft, WarningFilled, Connection, TrendCharts, Monitor, Document } from '@element-plus/icons-vue'
import { useReportStore } from '@/stores/report'
import { THREAT_LEVEL_TYPES, THREAT_LEVEL_LABELS } from '@/types/report'

const route = useRoute()
const reportStore = useReportStore()
const loading = ref(false)

const report = computed(() => reportStore.currentReport)

const threatType = computed(() => {
  if (!report.value) return 'info'
  return THREAT_LEVEL_TYPES[report.value.threatLevel] || 'info'
})

const threatLabel = computed(() => {
  if (!report.value) return ''
  return THREAT_LEVEL_LABELS[report.value.threatLevel] || report.value.threatLevel
})

function formatTime(t: string) {
  if (!t) return '-'
  return t.replace('T', ' ').substring(0, 19)
}

onMounted(async () => {
  loading.value = true
  try {
    await reportStore.fetchReport(Number(route.params.id))
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.report-detail {
  max-width: 1200px;
}
.page-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.page-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
  margin: 0;
}
.section-card {
  margin-bottom: 16px;
}
.raw-section {
  margin-bottom: 20px;
  padding-bottom: 20px;
  border-bottom: 1px solid #ebeef5;
}
.raw-section:last-child {
  border-bottom: none;
  margin-bottom: 0;
  padding-bottom: 0;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
  color: #303133;
  margin: 0 0 12px 0;
}
.section-body {
  font-size: 14px;
  line-height: 1.8;
  color: #606266;
  white-space: pre-wrap;
  background: #fafafa;
  padding: 16px;
  border-radius: 6px;
  border: 1px solid #ebeef5;
}
</style>
