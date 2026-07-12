<template>
  <el-dialog v-model="visible" title="创建任务" width="560px" :close-on-click-modal="false">
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
      @submit.prevent="handleSubmit"
    >
      <el-form-item label="任务名称" prop="taskName">
        <el-input v-model="form.taskName" placeholder="请输入任务名称" maxlength="100" />
      </el-form-item>
      <el-form-item label="任务类型" prop="taskType">
        <el-select v-model="form.taskType" placeholder="请选择任务类型" style="width: 100%">
          <el-option label="主机安全" value="host" />
          <el-option label="网络安全" value="network" />
          <el-option label="应用安全" value="app" />
          <el-option label="审计安全" value="audit" />
        </el-select>
      </el-form-item>
      <el-form-item label="参数配置">
        <el-input
          v-model="paramsText"
          type="textarea"
          :rows="6"
          placeholder='可选，JSON 格式，例如：{"target":"192.168.1.0/24","port_range":"1-1024"}'
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">
        创建
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, reactive, watch } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { createTask } from '@/api/task'
import type { CreateTaskRequest, TaskVO } from '@/types/task'

const emit = defineEmits<{
  created: [task: TaskVO]
}>()

const visible = defineModel<boolean>('visible', { default: false })

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive<CreateTaskRequest>({
  taskName: '',
  taskType: 'host',
  params: {}
})

const paramsText = ref('')

const rules: FormRules = {
  taskName: [
    { required: true, message: '请输入任务名称', trigger: 'blur' },
    { min: 2, max: 100, message: '长度在 2 到 100 个字符', trigger: 'blur' }
  ],
  taskType: [
    { required: true, message: '请选择任务类型', trigger: 'change' }
  ]
}

watch(visible, (val) => {
  if (val) {
    form.taskName = ''
    form.taskType = 'host'
    form.params = {}
    paramsText.value = ''
  }
})

watch(paramsText, (val) => {
  if (val.trim()) {
    try {
      form.params = JSON.parse(val.trim())
    } catch {
      // invalid JSON, keep current params
    }
  } else {
    form.params = {}
  }
})

async function handleSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    const res = await createTask(form)
    ElMessage.success('任务创建成功')
    visible.value = false
    emit('created', res.data)
  } catch {
    // error handled by axios interceptor
  } finally {
    submitting.value = false
  }
}
</script>
