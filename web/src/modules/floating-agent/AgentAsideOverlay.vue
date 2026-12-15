<template>
  <div
    class="agent-aside-overlay"
    data-testid="agent-aside-overlay"
    role="complementary"
    aria-label="旁问回复"
    tabindex="-1"
    @keydown="onKeydown"
  >
    <div class="aside-head">
      <span class="aside-badge" data-testid="agent-aside-badge">旁问</span>
      <span v-if="question" class="aside-question" data-testid="agent-aside-question">{{ question }}</span>
      <button
        type="button"
        class="aside-close"
        data-testid="agent-aside-close"
        aria-label="关闭旁问"
        title="关闭旁问 (Esc)"
        @click="emit('close')"
      >
        ✕
      </button>
    </div>
    <p v-if="streaming && !content" class="aside-streaming" data-testid="agent-aside-streaming">
      <span class="thinking-spinner" aria-hidden="true" />
      <span>正在生成旁问回复…</span>
    </p>
    <div v-else-if="content" class="aside-body" data-testid="agent-aside-content">
      <AiMarkdownMessage :content="content" />
    </div>
    <p v-if="error" class="aside-error" data-testid="agent-aside-error">{{ error }}</p>
  </div>
</template>

<script setup lang="ts">
import AiMarkdownMessage from '@/components/AiMarkdownMessage.vue'

withDefaults(defineProps<{
  content?: string
  question?: string
  streaming?: boolean
  error?: string
}>(), { content: '', question: '', streaming: false, error: '' })

const emit = defineEmits<{ (e: 'close'): void }>()

function onKeydown(event: KeyboardEvent) {
  if (event.isComposing || event.keyCode === 229) return
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    emit('close')
  }
}
</script>

<style scoped>
.agent-aside-overlay {
  flex: 0 0 auto;
  margin: 0 14px 8px;
  border: 1px solid #ddd6fe;
  border-radius: 12px;
  background: #f5f3ff;
  padding: 10px 12px;
  max-height: 220px;
  overflow-y: auto;
  font-size: 13px;
  color: #1e293b;
  outline: none;
}

.aside-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.aside-badge {
  flex: 0 0 auto;
  font-size: 11px;
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 999px;
  background: #ede9fe;
  color: #6d28d9;
}

.aside-question {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: #7c3aed;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.aside-close {
  flex: 0 0 auto;
  border: none;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
  font-size: 14px;
  line-height: 1;
  padding: 2px 4px;
  border-radius: 6px;
}

.aside-close:hover {
  color: #6d28d9;
  background: #ede9fe;
}

.aside-body {
  overflow-wrap: anywhere;
  line-height: 1.5;
}

.aside-streaming {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 12px;
  color: #6d28d9;
}

.aside-error {
  margin: 6px 0 0;
  font-size: 12px;
  color: #b91c1c;
}

.thinking-spinner {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  border: 2px solid #ddd6fe;
  border-top-color: #7c3aed;
  animation: aside-spin 0.75s linear infinite;
  flex-shrink: 0;
}

@keyframes aside-spin {
  to { transform: rotate(360deg); }
}
</style>
