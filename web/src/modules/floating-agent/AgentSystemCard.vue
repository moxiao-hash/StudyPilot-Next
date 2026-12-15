<template>
  <div
    class="agent-system-card"
    data-testid="agent-system-card"
    :data-command="commandName || undefined"
    role="group"
    :aria-label="`系统信息：${title}`"
  >
    <div class="system-head">
      <span class="system-badge" data-testid="agent-system-card-badge">{{ badgeLabel }}</span>
      <span class="system-title" data-testid="agent-system-card-title">{{ title }}</span>
      <button
        type="button"
        class="system-close"
        data-testid="agent-system-card-close"
        aria-label="关闭系统信息"
        title="关闭"
        @click="emit('dismiss')"
      >
        ✕
      </button>
    </div>
    <div class="system-body" data-testid="agent-system-card-content">
      <AiMarkdownMessage :content="message.content" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import AiMarkdownMessage from '@/components/AiMarkdownMessage.vue'

export interface AgentSystemCardView {
  /** 触发命令名（不带斜杠），如 status/context/cost/help/compact。 */
  command?: string
  title?: string
  content: string
}

const props = defineProps<{ message: AgentSystemCardView }>()

const emit = defineEmits<{ (e: 'dismiss'): void }>()

const COMMAND_LABELS: Record<string, string> = {
  status: '会话状态',
  context: '上下文',
  cost: '花费',
  help: '帮助',
  compact: '上下文已压缩',
}

const commandName = computed(() => props.message.command)
const title = computed(() => props.message.title || (commandName.value ? COMMAND_LABELS[commandName.value] ?? `/${commandName.value}` : '系统信息'))
const badgeLabel = computed(() => commandName.value ? `/${commandName.value}` : '系统')
</script>

<style scoped>
.agent-system-card {
  align-self: flex-start;
  max-width: 92%;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #f8fafc;
  padding: 10px 12px;
  font-size: 13px;
  color: #1e293b;
  overflow-wrap: anywhere;
}

.system-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.system-badge {
  flex: 0 0 auto;
  font-size: 11px;
  font-weight: 700;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
}

.system-title {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  font-weight: 600;
  color: #475569;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.system-close {
  flex: 0 0 auto;
  border: none;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
  font-size: 13px;
  line-height: 1;
  padding: 2px 4px;
  border-radius: 6px;
}

.system-close:hover {
  color: #0f172a;
  background: #e2e8f0;
}

.system-body {
  line-height: 1.5;
}
</style>
