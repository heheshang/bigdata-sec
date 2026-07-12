<template>
  <div class="task-detail">
    <div class="page-header">
      <el-button text @click="$router.back()">
        <el-icon><ArrowLeft /></el-icon>
        返回
      </el-button>
      <h2 class="page-title">任务详情</h2>
    </div>

    <div v-loading="loading">
      <el-card shadow="hover" class="section-card" v-if="task">
        <template #header>基本信息</template>
        <el-descriptions :column="2" border>
          <el-descriptions-item label="任务 ID">{{ task.id }}</el-descriptions-item>
          <el-descriptions-item label="任务名称">{{ task.taskName }}</el-descriptions-item>
          <el-descriptions-item label="任务类型">{{ typeLabel(task.taskType) }}</el-descriptions-item>
          <el-descriptions-item label="启用状态">
            <el-tag :type="task.enabled ? 'success' : 'info'" size="small">
              {{ task.enabled ? '启用' : '禁用' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="创建人">{{ task.createdBy || '-' }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(task.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="更新时间">{{ formatTime(task.updatedAt || '') }}</el-descriptions-item>
          <el-descriptions-item label="参数">
            <pre class="params-json">{{ task.params ? JSON.stringify(task.params, null, 2) : '-' }}</pre>
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card shadow="hover" class="section-card" v-if="task">
        <template #header>
          <span>操作</span>
        </template>
        <div class="action-buttons">
          <el-button
            v-if="canStart"
            type="success"
            :loading="actionLoading"
            @click="handleStart"
          >
            启动任务
          </el-button>
          <el-button
            v-if="canCancel"
            type="warning"
            :loading="actionLoading"
            @click="handleCancel"
          >
            取消任务
          </el-button>
          <template v-if="needsReview">
            <el-button
              type="primary"
              :loading="actionLoading"
              @click="handleReview('approve')"
            >
              审核通过 (Approve)
            </el-button>
            <el-button
              type="danger"
              :loading="actionLoading"
              @click="handleReview('dismiss')"
            >
              驳回 (Dismiss)
            </el-button>
          </template>
          <el-tag v-if="!canStart && !canCancel && !needsReview" type="info" effect="plain">
            当前状态无可执行操作
          </el-tag>
        </div>
      </el-card>

      <el-card shadow="hover" class="section-card" v-if="task">
        <template #header>执行历史</template>
        <el-table :data="task.executions" stripe style="width: 100%">
          <el-table-column prop="id" label="执行 ID" width="80" />
          <el-table-column label="Pipeline ID" width="200">
            <template #default="{ row }">
              <span v-if="row.pipelineId" style="font-family: monospace; font-size: 12px;">{{ row.pipelineId }}</span>
              <span v-else class="no-data">-</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="130">
            <template #default="{ row }">
              <TaskStatusTag :status="row.status" />
            </template>
          </el-table-column>
          <el-table-column label="开始时间" width="170">
            <template #default="{ row }">{{ formatTime(row.startedAt) }}</template>
          </el-table-column>
          <el-table-column label="结束时间" width="170">
            <template #default="{ row }">{{ formatTime(row.finishedAt) }}</template>
          </el-table-column>
          <el-table-column label="错误信息" min-width="200">
            <template #default="{ row }">
              <span v-if="row.errorMessage" style="color: #f56c6c">{{ row.errorMessage }}</span>
              <span v-else class="no-data">-</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft } from '@element-plus/icons-vue'
import { useTaskStore } from '@/stores/task'
import TaskStatusTag from '@/components/TaskStatusTag.vue'
import { TASK_TYPE_LABELS, resolveStatus } from '@/types/task'

const route = useRoute()
const taskStore = useTaskStore()
const loading = ref(false)
const actionLoading = ref(false)

const task = computed(() => taskStore.currentTask)

const currentStatus = computed(() => {
  if (!task.value) return null
  return resolveStatus(task.value)
})

const canStart = computed(() => {
  return currentStatus.value === 'PENDING' || currentStatus.value === 'FAILED'
})

const canCancel = computed(() => {
  return currentStatus.value === 'QUEUED' || currentStatus.value === 'RUNNING' || currentStatus.value === 'AI_PENDING'
})

const needsReview = computed(() => {
  return currentStatus.value === 'PENDING_MANUAL_REVIEW'
})

function typeLabel(type: string) {
  return TASK_TYPE_LABELS[type as keyof typeof TASK_TYPE_LABELS] || type
}

function formatTime(t: string) {
  if (!t) return '-'
  return t.replace('T', ' ').substring(0, 19)
}

async function handleStart() {
  if (!task.value) return
  try {
    await ElMessageBox.confirm('确定启动此任务?', '确认', { type: 'info' })
    actionLoading.value = true
    await taskStore.startExistingTask(task.value.id)
    ElMessage.success('任务已启动')
  } catch {
    // cancelled or error
  } finally {
    actionLoading.value = false
  }
}

async function handleCancel() {
  if (!task.value) return
  try {
    await ElMessageBox.confirm('确定取消此任务?', '确认', { type: 'warning' })
    actionLoading.value = true
    await taskStore.cancelExistingTask(task.value.id)
    ElMessage.success('任务已取消')
  } catch {
    // cancelled or error
  } finally {
    actionLoading.value = false
  }
}

async function handleReview(action: 'approve' | 'dismiss') {
  if (!task.value) return
  const label = action === 'approve' ? '审核通过' : '驳回'
  try {
    await ElMessageBox.confirm(`确定${label}此任务?`, '确认', {
      type: action === 'approve' ? 'info' : 'warning'
    })
    actionLoading.value = true
    await taskStore.reviewExistingTask(task.value.id, action)
    ElMessage.success(`${label}成功`)
  } catch {
    // cancelled or error
  } finally {
    actionLoading.value = false
  }
}

onMounted(async () => {
  loading.value = true
  try {
    await taskStore.fetchTask(Number(route.params.id))
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.task-detail {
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
.params-json {
  margin: 0;
  font-size: 13px;
  background: #f5f7fa;
  padding: 8px;
  border-radius: 4px;
  max-height: 200px;
  overflow-y: auto;
  white-space: pre-wrap;
}
.action-buttons {
  display: flex;
  gap: 12px;
  align-items: center;
}
.no-data {
  color: #c0c4cc;
}
</style>
