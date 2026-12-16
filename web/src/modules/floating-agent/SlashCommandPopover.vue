<template>
  <div
    v-if="argHintInfo"
    class="slash-arg-hint"
    data-testid="slash-arg-hint"
    role="status"
  >
    <span class="slash-arg-hint-cmd">/{{ argHintInfo.name }}</span>
    <span class="slash-arg-hint-text">{{ argHintInfo.hint }}</span>
    <span v-if="argHintInfo.description" class="slash-arg-hint-desc">{{ argHintInfo.description }}</span>
  </div>
  <div
    v-else
    ref="listbox"
    class="slash-popover"
    data-testid="slash-popover"
    role="listbox"
    :aria-label="'斜杠命令'"
    @keydown="onKeydown"
  >
    <template v-for="group in groups" :key="group.kind">
      <p class="slash-group-label" data-testid="slash-group-label">{{ group.label }}</p>
      <button
        v-for="item in group.items"
        :key="item.name"
        type="button"
        class="slash-item"
        :class="{ 'is-active': flatIndexOf(item) === activeIndex }"
        role="option"
        :aria-selected="flatIndexOf(item) === activeIndex"
        data-testid="slash-item"
        :data-command="item.name"
        :data-kind="item.kind"
        tabindex="-1"
        @mousedown.prevent
        @click="emit('select', item)"
        @mouseenter="activeIndex = flatIndexOf(item)"
      >
        <span class="slash-item-name">/{{ item.name }}</span>
        <span v-if="item.argHint" class="slash-item-arg">{{ item.argHint }}</span>
        <span class="slash-item-desc">{{ item.description }}</span>
      </button>
    </template>
    <p v-if="items.length === 0" class="slash-empty" data-testid="slash-popover-empty">无匹配命令，试试 /help</p>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { SlashCommandDefinition } from './slashCommands'

export interface SlashArgHintInfo {
  name: string
  hint: string
  description?: string
}

const props = withDefaults(defineProps<{
  items: SlashCommandDefinition[]
  argHintInfo?: SlashArgHintInfo | null
}>(), { argHintInfo: null })

const emit = defineEmits<{
  (e: 'select', def: SlashCommandDefinition): void
  (e: 'dismiss'): void
}>()

const activeIndex = ref(0)

const groups = computed(() => [
  { kind: 'command', label: '命令', items: props.items.filter(def => def.kind === 'command') },
  { kind: 'skill', label: '技能', items: props.items.filter(def => def.kind === 'skill') },
].filter(group => group.items.length))

const orderedItems = computed(() => groups.value.flatMap(group => group.items))
watch(orderedItems, () => { activeIndex.value = 0 })
const listbox = ref<HTMLElement | null>(null)
watch(activeIndex, () => {
  listbox.value?.querySelector('[aria-selected="true"]')?.scrollIntoView?.({ block: 'nearest' })
}, { flush: 'post' })

function flatIndexOf(def: SlashCommandDefinition): number {
  return orderedItems.value.findIndex(i => i.name === def.name)
}

function move(delta: number): boolean {
  if (props.argHintInfo || props.items.length === 0) return false
  const len = props.items.length
  activeIndex.value = ((activeIndex.value + delta) % len + len) % len
  return true
}

function selectActive(): boolean {
  if (props.argHintInfo) return false
  const def = orderedItems.value[activeIndex.value]
  if (!def) return false
  emit('select', def)
  return true
}

/**
 * 键盘处理：ArrowUp/ArrowDown 移动，Shift+Tab 向上移动，Tab 补齐当前命令，Enter 选中，Escape 关闭。
 * IME 组合输入期间（isComposing / keyCode 229）一律放行，绝不误触发。
 * 返回 true 表示已处理（调用方应 preventDefault 并阻止提交）。
 */
function handleKeydown(event: KeyboardEvent): boolean {
  if (event.isComposing || event.keyCode === 229) return false
  switch (event.key.toLowerCase()) {
    case 'arrowdown':
      return move(1)
    case 'arrowup':
      return move(-1)
    case 'tab':
      return event.shiftKey ? move(-1) : selectActive()
    case 'enter': {
      if (props.items.length === 0 && !props.argHintInfo) {
        emit('dismiss')
        return true
      }
      return selectActive()
    }
    case 'escape':
      emit('dismiss')
      return true
    default:
      return false
  }
}

function onKeydown(event: KeyboardEvent) {
  if (handleKeydown(event)) {
    event.preventDefault()
    event.stopPropagation()
  }
}

defineExpose({ handleKeydown })
</script>

<style scoped>
.slash-popover {
  max-height: min(220px, 40dvh);
  overflow-y: auto;
  margin-bottom: 8px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
  box-shadow: 0 10px 25px -12px rgba(15, 23, 42, 0.25);
  padding: 6px;

}

.slash-group-label {
  margin: 4px 6px 2px;
  font-size: 11px;
  font-weight: 600;
  color: #94a3b8;
  letter-spacing: 0.04em;
}

.slash-item {
  display: flex;
  align-items: baseline;
  gap: 8px;
  width: 100%;
  text-align: left;
  padding: 6px 8px;
  border: none;
  border-radius: 8px;
  background: transparent;
  cursor: pointer;
  font-size: 13px;
  color: #1e293b;
}

.slash-item.is-active {
  background: #eef2ff;
}

.slash-item-name {
  font-weight: 700;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  color: #4338ca;
  flex: 0 0 auto;
}

.slash-item-arg {
  color: #94a3b8;
  font-size: 12px;
  flex: 0 0 auto;
}

.slash-item-desc {
  color: #64748b;
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.slash-empty {
  margin: 6px;
  font-size: 12px;
  color: #94a3b8;
}

.slash-arg-hint {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 8px;
  padding: 7px 10px;
  border: 1px solid #e0e7ff;
  border-radius: 10px;
  background: #eef2ff;
  font-size: 12px;
  color: #3730a3;
}

.slash-arg-hint-cmd {
  font-weight: 700;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.slash-arg-hint-text {
  font-weight: 600;
}

.slash-arg-hint-desc {
  color: #6366f1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
