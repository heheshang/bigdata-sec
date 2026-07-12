<template>
  <el-container class="app-layout">
    <el-aside width="220px" class="app-aside">
      <div class="app-logo">
        <span class="app-logo__icon">🛡️</span>
        <span class="app-logo__text">BigData SOC</span>
      </div>
      <el-menu
        :default-active="activeMenu"
        router
        :collapse="false"
        class="app-menu"
      >
        <el-menu-item index="/">
          <el-icon><DataAnalysis /></el-icon>
          <span>仪表盘</span>
        </el-menu-item>
        <el-menu-item index="/tasks">
          <el-icon><List /></el-icon>
          <span>任务管理</span>
        </el-menu-item>
        <el-menu-item index="/reports">
          <el-icon><Document /></el-icon>
          <span>报告查看</span>
        </el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="app-header">
        <div class="app-header__title">{{ pageTitle }}</div>
        <div class="app-header__info">
          <el-tag type="info" size="small">开发环境</el-tag>
        </div>
      </el-header>
      <el-main class="app-main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { DataAnalysis, List, Document } from '@element-plus/icons-vue'

const route = useRoute()

const activeMenu = computed(() => route.path)

const pageTitle = computed(() => (route.meta?.title as string) || 'BigData SOC')
</script>

<style scoped>
.app-layout {
  height: 100vh;
  overflow: hidden;
}
.app-aside {
  background-color: #001529;
  overflow-y: auto;
}
.app-logo {
  height: 60px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.1);
}
.app-logo__icon {
  font-size: 24px;
}
.app-logo__text {
  font-size: 18px;
  font-weight: 600;
  color: #fff;
}
.app-menu {
  border-right: none;
}
.app-menu .el-menu-item {
  color: rgba(255, 255, 255, 0.65);
}
.app-menu .el-menu-item.is-active {
  color: #409eff;
  background-color: rgba(64, 158, 255, 0.1);
}
.app-menu .el-menu-item:hover {
  background-color: rgba(255, 255, 255, 0.08);
}
.app-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24px;
  background: #fff;
  border-bottom: 1px solid #e4e7ed;
  height: 60px;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.04);
}
.app-header__title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
}
.app-main {
  background-color: #f0f2f5;
  padding: 20px;
  overflow-y: auto;
  height: calc(100vh - 60px);
}
</style>
