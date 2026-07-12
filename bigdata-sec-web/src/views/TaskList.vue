<template>
  <div class="task-list">
    <div class="page-header">
      <h2 class="page-title">任务管理</h2>
      <el-button type="primary" @click="showCreateForm = true">
        <el-icon><Plus /></el-icon>
        创建任务
      </el-button>
    </div>

    <el-card shadow="hover" class="filter-card">
      <el-form :inline="true" :model="filters" size="default">
        <el-form-item label="状态">
          <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 140px">
            <el-option label="待执行" value="PENDING" />
            <el-option label="排队中" value="QUEUED" />
            <el-option label="运行中" value="RUNNING" />
            <el-option label="AI研判中" value="AI_PENDING" />
            <el-option label="待人工审核" value="PENDING_MANUAL_REVIEW" />
            <el-option label="成功" value="SUCCESS" />
            <el-option label="失败" value="FAILED" />
            <el-option label="已取消" value="CANCELLED" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="filters.taskType" placeholder="全部类型" clearable style="width: 140px">
            <el-option label="主机安全" value="host" />
            <el-option label="网络安全" value="network" />
            <el-option label="应用安全" value="app" />
            <el-option label="审计安全" value="audit" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">查询</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="hover">
      <el-table :data="taskStore.tasks" v-loading="taskStore.loading" stripe style="width: 100%">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="taskName" label="任务名称" min-width="180">
          <template #default="{ row }">
            <el-link type="primary" @click="$router.push(`/tasks/${row.id}`)">{{ row.taskName }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="taskType" label="类型" width="90">
          <template #default="{ row }">
            {{ typeLabel(row.taskType) }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="130">
          <template #default="{ row }">
            <TaskStatusTag :status="latestExecution(row)?.status || 'PENDING'" />
          </template>
        </el-table-column>
        <el-table-column prop="createdBy" label="创建人" width="120" />
        <el-table-column prop="createdAt" label="创建时间" width="170">
          <template #default="{ row }">
            {{ formatTime(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="250" fixed="right">
          <template #default="{ row }">
            <el-button text type="primary" size="small" @click="$router.push(`/tasks/${row.id}`)">详情</el-button>
            <el-button
              v-if="canStart(row)"
              text
              type="success"
              size="small"
              @click="handleStart(row)"
            >启动</el-button>
            <el-button
              v-if="canCancel(row)"
              text
              type="warning"
              size="small"
              @click="handleCancel(row)"
            >取消</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrap">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="pageSize"
          :total="taskStore.totalElements"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @change="handlePageChange"
        />
      </div>
    </el-card>

    <TaskCreateForm v-model:visible="showCreateForm" @created="onTaskCreated" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, reactive, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { useTaskStore } from '@/stores/task'
import TaskStatusTag from '@/components/TaskStatusTag.vue'
import TaskCreateForm from '@/components/TaskCreateForm.vue'
import { TASK_TYPE_LABELS } from '@/types/task'
import type { TaskVO } from '@/types/task'

const route = useRoute()
const router = useRouter()
const taskStore = useTaskStore()

const showCreateForm = ref(false)
const page = ref(1)
const pageSize = ref(20)

const filters = reactive({
  status: (route.query.status as string) || '',
  taskType: ''
})

function latestExecution(row: TaskVO) {
  const execs = row.executions
  if (!execs || execs.length === 0) return null
  return execs[execs.length - 1]
}

function typeLabel(type: string) {
  return TASK_TYPE_LABELS[type as keyof typeof TASK_TYPE_LABELS] || type
}

function formatTime(t: string) {
  if (!t) return '-'
  return t.replace('T', ' ').substring(0, 19)
}

function canStart(row: TaskVO) {
  const status = latestExecution(row)?.status
  return status === 'PENDING' || status === 'FAILED'
}

function canCancel(row: TaskVO) {
  const status = latestExecution(row)?.status
  return status === 'QUEUED' || status === 'RUNNING' || status === 'AI_PENDING'
}

async function loadTasks() {
  await taskStore.fetchTasks(
    page.value - 1,
    pageSize.value,
    filters.status || undefined,
    filters.taskType || undefined
  )
}

function handleSearch() {
  page.value = 1
  loadTasks()
}

function handleReset() {
  filters.status = ''
  filters.taskType = ''
  page.value = 1
  loadTasks()
}

function handlePageChange() {
  loadTasks()
}

async function handleStart(row: TaskVO) {
  try {
    await ElMessageBox.confirm(`确定启动任务「${row.taskName}」?`, '确认', { type: 'info' })
    await taskStore.startExistingTask(row.id)
    ElMessage.success('任务已启动')
    loadTasks()
  } catch {
    // cancelled or error
  }
}

async function handleCancel(row: TaskVO) {
  try {
    await ElMessageBox.confirm(`确定取消任务「${row.taskName}」?`, '确认', { type: 'warning' })
    await taskStore.cancelExistingTask(row.id)
    ElMessage.success('任务已取消')
    loadTasks()
  } catch {
    // cancelled or error
  }
}

function onTaskCreated() {
  loadTasks()
}

onMounted(() => {
  loadTasks()
})
</script>

<style scoped>
.task-list {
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
.filter-card {
  margin-bottom: 16px;
}
.pagination-wrap {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
