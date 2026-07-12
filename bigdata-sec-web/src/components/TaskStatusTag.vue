<template>
  <el-tag :type="tagType" size="small" effect="plain">
    {{ label }}
  </el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TaskStatus } from '@/types/task'
import { TASK_STATUS_LABELS, TASK_STATUS_TYPES } from '@/types/task'

const props = defineProps<{
  status: TaskStatus
}>()

const label = computed(() => TASK_STATUS_LABELS[props.status] || props.status)
const tagType = computed(() => TASK_STATUS_TYPES[props.status] || 'info')
</script>
