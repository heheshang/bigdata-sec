<template>
  <el-card shadow="hover" class="stat-card" @click="$emit('click')">
    <div class="stat-card__inner">
      <div class="stat-card__icon" :style="{ background: bgColor }">
        <el-icon :size="28"><component :is="icon" /></el-icon>
      </div>
      <div class="stat-card__info">
        <div class="stat-card__value">{{ value }}</div>
        <div class="stat-card__label">{{ label }}</div>
      </div>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import type { Component } from 'vue'

defineProps<{
  label: string
  value: number | string
  icon: Component | string
  bgColor?: string
}>()

defineEmits<{
  click: []
}>()
</script>

<style scoped>
.stat-card {
  cursor: pointer;
  transition: transform 0.2s;
}
.stat-card:hover {
  transform: translateY(-2px);
}
.stat-card__inner {
  display: flex;
  align-items: center;
  gap: 16px;
}
.stat-card__icon {
  width: 56px;
  height: 56px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}
.stat-card__value {
  font-size: 28px;
  font-weight: 700;
  line-height: 1.2;
  color: #303133;
}
.stat-card__label {
  font-size: 14px;
  color: #909399;
  margin-top: 2px;
}
</style>
