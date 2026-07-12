import { defineStore } from 'pinia'
import { ref } from 'vue'
import { listTasks, getTask, createTask, startTask, cancelTask, reviewTask } from '@/api/task'
import type { TaskVO, CreateTaskRequest, PageResponse, TaskStatus, TaskType } from '@/types/task'

export const useTaskStore = defineStore('task', () => {
  const tasks = ref<TaskVO[]>([])
  const currentTask = ref<TaskVO | null>(null)
  const totalElements = ref(0)
  const totalPages = ref(0)
  const loading = ref(false)

  async function fetchTasks(page: number = 0, size: number = 20, status?: string, taskType?: string) {
    loading.value = true
    try {
      const res = await listTasks(page, size, status, taskType)
      tasks.value = res.data.content
      totalElements.value = res.data.totalElements
      totalPages.value = res.data.totalPages
    } finally {
      loading.value = false
    }
  }

  async function fetchTask(id: number) {
    const res = await getTask(id)
    currentTask.value = res.data
    return res.data
  }

  async function createNewTask(request: CreateTaskRequest) {
    const res = await createTask(request)
    return res.data
  }

  async function startExistingTask(id: number) {
    const res = await startTask(id)
    currentTask.value = res.data
    return res.data
  }

  async function cancelExistingTask(id: number) {
    const res = await cancelTask(id)
    currentTask.value = res.data
    return res.data
  }

  async function reviewExistingTask(id: number, action: 'approve' | 'dismiss') {
    const res = await reviewTask(id, action)
    currentTask.value = res.data
    return res.data
  }

  async function fetchAllTasks(status?: string, taskType?: string) {
    const allTasks: TaskVO[] = []
    let page = 0
    const size = 100
    let hasMore = true
    while (hasMore) {
      const res = await listTasks(page, size, status, taskType)
      allTasks.push(...res.data.content)
      hasMore = !res.data.last
      page++
    }
    return allTasks
  }

  return {
    tasks,
    currentTask,
    totalElements,
    totalPages,
    loading,
    fetchTasks,
    fetchTask,
    createNewTask,
    startExistingTask,
    cancelExistingTask,
    reviewExistingTask,
    fetchAllTasks
  }
})
