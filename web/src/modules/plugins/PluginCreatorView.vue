<template>
  <div class="plugin-creator-shell">
    <component :is="AgentPanel" v-if="AgentPanel" />
    <div v-else class="creator-fallback-wrap">
      <div class="creator-fallback-card" data-testid="creator-runtime-fallback">
        <span class="fallback-badge">✨ 创造模式</span>
        <h1 class="fallback-title">插件创造模式暂不可用</h1>
        <p class="fallback-desc">
          当前构建未启用 Agent 运行时，请通过本地开发环境或启用 HTTP Agent 网关后使用。
        </p>
        <div class="fallback-actions">
          <RouterLink class="fallback-btn-primary" to="/plugins">返回插件中心</RouterLink>
          <RouterLink class="fallback-btn-secondary" to="/settings?section=ai">模型设置</RouterLink>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { defineAsyncComponent, type Component } from 'vue'

const isAgentRuntimeEnabled =
  import.meta.env.DEV || import.meta.env.VITE_AGENT_GATEWAY === 'http'

const AgentPanel: Component | null = isAgentRuntimeEnabled
  ? defineAsyncComponent(() => import('./PluginCreatorAgentPanel.vue'))
  : null
</script>

<style scoped>
.plugin-creator-shell {
  min-height: 100%;
  display: flex;
  flex-direction: column;
}

.creator-fallback-wrap {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 20px;
}

.creator-fallback-card {
  max-width: 480px;
  width: 100%;
  padding: 32px 28px;
  border-radius: 20px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--border, #e5e7eb);
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.06);
  text-align: center;
}

.fallback-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  color: var(--accent, #2563eb);
  background: rgba(37, 99, 235, 0.08);
  margin-bottom: 14px;
}

.fallback-title {
  margin: 0 0 10px;
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary, #111827);
}

.fallback-desc {
  margin: 0 0 24px;
  font-size: 14px;
  line-height: 1.6;
  color: var(--text-secondary, #6b7280);
}

.fallback-actions {
  display: flex;
  justify-content: center;
  gap: 12px;
  flex-wrap: wrap;
}

.fallback-btn-primary,
.fallback-btn-secondary {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 9px 18px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 500;
  text-decoration: none;
  transition: opacity 0.15s ease, background-color 0.15s ease;
}

.fallback-btn-primary {
  background: var(--accent, #2563eb);
  color: #ffffff;
}

.fallback-btn-secondary {
  background: var(--surface-subtle, #f3f4f6);
  color: var(--text-primary, #111827);
  border: 1px solid var(--border, #e5e7eb);
}
</style>
