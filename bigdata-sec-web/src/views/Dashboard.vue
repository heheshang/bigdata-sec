<template>
  <div class="dashboard">
    <h2 class="page-title">运营概览</h2>

    <el-row :gutter="20" class="stat-row">
      <el-col :span="6">
        <StatCard label="任务总数" :value="stats.total" icon="Coin" bgColor="#409eff" @click="goTasks()" />
      </el-col>
      <el-col :span="6">
        <StatCard label="运行中" :value="stats.running" icon="VideoPlay" bgColor="#e6a23c" @click="goTasks('RUNNING')" />
      </el-col>
      <el-col :span="6">
        <StatCard label="待人工审核" :value="stats.pendingReview" icon="WarningFilled" bgColor="#f56c6c" @click="goTasks('PENDING_MANUAL_REVIEW')" />
      </el-col>
      <el-col :span="6">
        <StatCard label="成功" :value="stats.success" icon="CircleCheck" bgColor="#67c23a" @click="goTasks('SUCCESS')" />
      </el-col>
    </el-row>

    <el-row :gutter="20" class="stat-row">
      <el-col :span="6">
        <StatCard label="失败" :value="stats.failed" icon="CircleClose" bgColor="#f56c6c" @click="goTasks('FAILED')" />
      </el-col>
      <el-col :span="6">
        <StatCard label="已取消" :value="stats.cancelled" icon="Remove" bgColor="#909399" @click="goTasks('CANCELLED')" />
      </el-col>
    </el-row>

    <el-card class="section-card" shadow="hover">
      <template #header>
        <div class="section-header">
          <span>近期任务</span>
          <el-button text type="primary" @click="$router.push('/tasks')">查看全部</el-button>
        </div>
      </template>
      <el-table :data="recentTasks" v-loading="loading" stripe style="width: 100%">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="taskName" label="任务名称" min-width="180">
          <template #default="{ row }">
            <el-link type="primary" @click="$router.push(`/tasks/${row.id}`)">{{ row.taskName }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="taskType" label="类型" width="100">
          <template #default="{ row }">
            {{ typeLabel(row.taskType) }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="130">
          <template #default="{ row }">
            <TaskStatusTag :status="row.executions?.[0]?.status || 'PENDING'" />
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="170">
          <template #default="{ row }">
            {{ formatTime(row.createdAt) }}
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRouter } from 'vue-router'
import { useTaskStore } from '@/stores/task'
import StatCard from '@/components/StatCard.vue'
import TaskStatusTag from '@/components/TaskStatusTag.vue'
import { TASK_TYPE_LABELS } from '@/types/task'
import type { TaskVO } from '@/types/task'

const router = useRouter()
const taskStore = useTaskStore()
const loading = ref(false)
const allTasks = ref<TaskVO[]>([])

const stats = computed(() => {
  const tasks = allTasks.value
  return {
    total: tasks.length,
    running: tasks.filter(t => ['RUNNING', 'AI_PENDING'].includes(t.executions?.[0]?.status || '')).length,
    pendingReview: tasks.filter(t => (t.executions?.[0]?.status || '') === 'PENDING_MANUAL_REVIEW').length,
    success: tasks.filter(t => (t.executions?.[0]?.status || '') === 'SUCCESS').length,
    failed: tasks.filter(t => (t.executions?.[0]?.status || '') === 'FAILED').length,
    cancelled: tasks.filter(t => (t.executions?.[0]?.status || '') === 'CANCELLED').length
  }
})

const recentTasks = computed(() => allTasks.value.slice(0, 10))

function typeLabel(type: string) {
  return TASK_TYPE_LABELS[type as keyof typeof TASK_TYPE_LABELS] || type
}

function formatTime(t: string) {
  if (!t) return '-'
  return t.replace('T', ' ').substring(0, 19)
}

function goTasks(status?: string) {
  if (status) {
    router.push({ path: '/tasks', query: { status } })
  } else {
    router.push('/tasks')
  }
}

onMounted(async () => {
  loading.value = true
  try {
    allTasks.value = await taskStore.fetchAllTasks()
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.dashboard {
  max-width: 1200px;
}
.page-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
  margin: 0 0 20px 0;
}
.stat-row {
  margin-bottom: 20px;
}
.section-card {
  margin-top: 8px;
}
.section-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
</style>
