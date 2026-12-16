<template>
  <div
    class="creator-page"
    data-testid="plugin-creator-panel"
    @dragover.prevent
    @drop.prevent="onPanelDrop"
  >
    <!-- Subtle top utility bar -->
    <header class="creator-topbar">
      <RouterLink class="topbar-back" to="/plugins" data-testid="creator-back-link">
        ← 返回插件中心
      </RouterLink>
      <div class="topbar-actions">
        <button
          type="button"
          class="topbar-btn"
          data-testid="creator-history-btn"
          @click="store.toggleHistory()"
        >
          历史会话
        </button>
        <button
          type="button"
          class="topbar-btn"
          data-testid="creator-new-session-btn"
          @click="onNewSession"
        >
          新建对话
        </button>
        <RouterLink class="topbar-btn" to="/settings?section=ai" data-testid="creator-settings-link">
          模型设置
        </RouterLink>
      </div>
    </header>

    <!-- History drawer -->
    <div
      v-if="store.showHistory"
      class="creator-history-drawer"
      data-testid="creator-history-list"
      role="region"
      aria-label="历史会话列表"
    >
      <div class="history-drawer-inner">
        <p v-if="store.sessionHistory.length === 0" class="history-empty">
          暂无历史会话
        </p>
        <button
          v-for="item in store.sessionHistory"
          :key="item.sessionId"
          type="button"
          class="history-item"
          :class="{ 'is-current': item.sessionId === store.sessionId }"
          data-testid="creator-history-item"
          :data-session-id="item.sessionId"
          @click="store.switchSession(item.sessionId)"
        >
          <span class="history-title">{{ item.title || '新对话' }}</span>
          <span v-if="item.sessionId === store.sessionId" class="history-tag">当前</span>
        </button>
      </div>
    </div>

    <p v-if="plugins.error" class="chat-error-line plugin-list-error" role="alert">
      无法刷新插件。{{ plugins.error }}
      <button class="btn-retry" type="button" @click="plugins.loadPlugins()">重试</button>
    </p>

    <!-- Empty / Welcome State -->
    <main v-if="isWelcomeState" class="creator-welcome" data-testid="creator-welcome-state">
      <div class="welcome-center">
        <span class="hero-badge">✨ 创造模式</span>
        <h1 class="hero-title">与 Agent 对话，创造你的专属插件</h1>
        <p class="hero-subtitle">
          描述你想要的学习工具、数据看板或网页嵌入，Agent 将为你自动设计与构建。
        </p>

        <AgentAsideOverlay
          v-if="store.asideReply"
          class="creator-aside"
          v-bind="store.asideReply"
          @close="store.dismissAside"
        />

        <!-- Floating rounded chat input box -->
        <form class="composer-box" data-testid="creator-composer-box" @submit.prevent="onSubmit">
          <input
            ref="fileInputRef"
            type="file"
            multiple
            class="sr-only-file"
            data-testid="creator-file-input"
            @change="onFileSelected"
          />

          <div v-if="store.attachmentError" class="attachment-error" data-testid="creator-attachment-error">
            {{ store.attachmentError }}
          </div>
          <div v-if="store.uploadingAttachment" class="attachment-uploading" data-testid="creator-attachment-uploading">
            <span class="thinking-spinner" aria-hidden="true" />
            <span>正在上传附件…</span>
          </div>
          <div v-if="store.pendingAttachments.length > 0" class="pending-attachments" data-testid="creator-pending-attachments">
            <div v-for="att in store.pendingAttachments" :key="att.attachmentId" class="pending-att-item">
              <img
                v-if="att.isImage"
                class="pending-att-thumb"
                :src="attachmentUrl(att.previewUrl)"
                :alt="att.filename"
              />
              <span v-else class="pending-att-icon" aria-hidden="true">📄</span>
              <span class="pending-att-name" :title="att.filename">{{ att.filename }}</span>
              <span class="pending-att-size">{{ formatSize(att.sizeBytes) }}</span>
              <button
                type="button"
                class="pending-att-remove"
                :aria-label="`移除 ${att.filename}`"
                @click="store.removePendingAttachment(att.attachmentId)"
              >
                ×
              </button>
            </div>
          </div>

          <SlashCommandPopover
            v-if="showSlashPopover"
            ref="slashPopover"
            :items="slashItems"
            :arg-hint-info="slashArgHint"
            @select="selectSlashCommand"
            @dismiss="slashDismissed = true"
          />
          <p v-if="store.slashError" class="attachment-error" data-testid="creator-slash-error" role="status">
            {{ store.slashError }}
          </p>

          <textarea
            ref="composerRef"
            v-model="inputQuery"
            class="composer-textarea"
            data-testid="creator-composer"
            rows="3"
            placeholder="描述你想创造的插件功能、交互方式或数据源，Enter 发送，Shift+Enter 换行…"
            aria-label="描述你想创造的插件"
            @compositionstart="composerComposing = true"
            @compositionend="composerComposing = false"
            @keydown="onComposerKeydown"
            @paste="onComposerPaste"
          />

          <div class="composer-bottom">
            <button
              type="button"
              class="btn-attach"
              data-testid="creator-attach-btn"
              title="上传图片或文件（支持粘贴或拖拽）"
              aria-label="上传图片或文件"
              :disabled="store.uploadingAttachment"
              @click="triggerFilePicker"
            >
              📎
            </button>
            <div class="composer-submit-group">
              <button
                v-if="!store.working"
                class="btn-send-circle"
                type="submit"
                data-testid="creator-send-btn"
                :disabled="!hasSlashInput && ((!inputQuery.trim() && store.pendingAttachments.length === 0) || store.uploadingAttachment || store.commandPending)"
                :aria-label="slashButtonLabel || '发送消息'"
                :title="slashButtonLabel || '发送'"
              >
                ↑
              </button>
              <template v-else>
                <button
                  v-if="inputQuery.trim()"
                  class="btn-steer"
                  type="button"
                  data-testid="creator-steer-btn"
                  @click="onSteer"
                >
                  {{ slashButtonLabel || '插话' }}
                </button>
                <button
                  class="btn-stop"
                  type="button"
                  data-testid="creator-stop-btn"
                  @click="store.requestStop()"
                >
                  停止
                </button>
              </template>
            </div>
          </div>
        </form>

        <p v-if="store.lastError" class="chat-error-line" data-testid="creator-error-line">
          {{ canRetry ? failureHint : '当前模型尚未配置 API Key，请先到「设置 → AI 与连接」填写并保存。' }}
          <button
            v-if="canRetry"
            type="button"
            class="btn-retry"
            data-testid="creator-retry-btn"
            :disabled="store.restarting"
            @click="onRetry"
          >
            重试
          </button>
          <RouterLink v-else class="btn-retry" to="/settings?section=ai">去设置</RouterLink>
        </p>

        <!-- Quick-prompt pills -->
        <div class="quick-pills" data-testid="creator-quick-pills">
          <button
            v-for="pill in QUICK_PROMPTS"
            :key="pill.label"
            type="button"
            class="quick-pill"
            :data-testid="`quick-pill-${pill.label}`"
            @click="applyPrompt(pill.prompt)"
          >
            {{ pill.label }}
          </button>
        </div>

        <!-- Starter prompts -->
        <div class="starter-cards" data-testid="creator-starter-cards">
          <button
            v-for="card in STARTER_CARDS"
            :key="card.title"
            type="button"
            class="starter-card"
            @click="applyPrompt(card.prompt)"
          >
            <span class="starter-card-title">{{ card.title }}</span>
            <span class="starter-card-desc">{{ card.desc }}</span>
          </button>
        </div>
      </div>
    </main>

    <!-- Active Chat State -->
    <main v-else class="creator-active" data-testid="creator-active-state">
      <div ref="scrollRegion" class="creator-stream-scroll" @scroll="onContentScroll">
        <div class="creator-stream">
          <template v-for="(msg, idx) in store.messages" :key="msg.role === 'system' ? `system-${msg.id}` : idx">
            <AgentSystemCard v-if="msg.role === 'system'" :message="msg" @dismiss="store.dismissSystemMessage(msg.id)" />
            <div v-else class="message-bubble" :class="`msg-${msg.role}`">
              <div v-if="msg.role === 'user' && msg.attachments?.length" class="msg-attachments">
                <template v-for="att in msg.attachments" :key="att.attachmentId">
                  <a
                    v-if="att.isImage"
                    class="msg-att-image-link"
                    :href="attachmentUrl(att.previewUrl)"
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    <img class="msg-att-image" :src="attachmentUrl(att.previewUrl)" :alt="att.filename" />
                  </a>
                  <span v-else class="msg-att-file">
                    📎 {{ att.filename }}（{{ formatSize(att.sizeBytes) }}）
                  </span>
                </template>
              </div>
              <template v-if="msg.role === 'user' && msg.skill">
                <span class="skill-pill" data-testid="creator-skill-pill">⚡ /{{ msg.skill.name }}</span>
                <div v-if="msg.skill.args" class="skill-args" data-testid="creator-skill-args">{{ msg.skill.args }}</div>
              </template>
              <AiMarkdownMessage v-else :content="msg.content" />
            </div>
          </template>

          <div
            v-if="store.activeTurn && store.activeTurn.textContent.trim().length > 0"
            class="message-bubble msg-assistant streaming"
          >
            <AiMarkdownMessage :content="store.activeTurn.textContent" />
          </div>

          <div
            v-if="store.working && !store.pendingQuestion"
            class="thinking-indicator"
            data-testid="creator-working-indicator"
            role="status"
            aria-live="polite"
          >
            <span class="thinking-spinner" aria-hidden="true" />
            <span class="thinking-text">{{ workingStatusLabel }}</span>
          </div>

          <AgentTaskActionCard
            v-for="action in store.taskActions"
            :key="action.actionId"
            :action="action"
            :busy="store.taskActionBusy[action.actionId]"
            @confirm="store.updateTaskAction(action.actionId, 'confirm')"
            @reject="store.updateTaskAction(action.actionId, 'reject')"
            @refresh="store.updateTaskAction(action.actionId, 'refresh')"
          />

          <PluginApprovalCard
            v-for="plugin in approvalPlugins"
            :key="plugin.id"
            :plugin="plugin"
            :blocked="store.working || plugins.loading"
            @approved="approvedPluginIds.add($event)"
          />

          <AgentQuestionCard
            v-if="store.pendingQuestion"
            :question="store.pendingQuestion"
            :submitting="store.questionSubmitting"
            @respond="onQuestionRespond"
          />

          <p v-if="store.lastError" class="chat-error-line" data-testid="creator-error-line">
            {{ failureHint }}
            <button
              v-if="canRetry"
              type="button"
              class="btn-retry"
              data-testid="creator-retry-btn"
              :disabled="store.restarting"
              @click="onRetry"
            >
              重试
            </button>
            <RouterLink v-else class="btn-retry" to="/settings?section=ai">去设置</RouterLink>
          </p>
        </div>
      </div>

      <!-- Docked bottom center composer -->
      <footer class="creator-docked-footer">
        <AgentAsideOverlay
          v-if="store.asideReply"
          class="creator-aside"
          v-bind="store.asideReply"
          @close="store.dismissAside"
        />
        <form class="composer-box composer-docked" data-testid="creator-composer-box" @submit.prevent="onSubmit">
          <input
            ref="fileInputRef"
            type="file"
            multiple
            class="sr-only-file"
            data-testid="creator-file-input"
            @change="onFileSelected"
          />

          <div v-if="store.attachmentError" class="attachment-error" data-testid="creator-attachment-error">
            {{ store.attachmentError }}
          </div>
          <div v-if="store.uploadingAttachment" class="attachment-uploading" data-testid="creator-attachment-uploading">
            <span class="thinking-spinner" aria-hidden="true" />
            <span>正在上传附件…</span>
          </div>
          <div v-if="store.pendingAttachments.length > 0" class="pending-attachments" data-testid="creator-pending-attachments">
            <div v-for="att in store.pendingAttachments" :key="att.attachmentId" class="pending-att-item">
              <img
                v-if="att.isImage"
                class="pending-att-thumb"
                :src="attachmentUrl(att.previewUrl)"
                :alt="att.filename"
              />
              <span v-else class="pending-att-icon" aria-hidden="true">📄</span>
              <span class="pending-att-name" :title="att.filename">{{ att.filename }}</span>
              <span class="pending-att-size">{{ formatSize(att.sizeBytes) }}</span>
              <button
                type="button"
                class="pending-att-remove"
                :aria-label="`移除 ${att.filename}`"
                @click="store.removePendingAttachment(att.attachmentId)"
              >
                ×
              </button>
            </div>
          </div>

          <SlashCommandPopover
            v-if="showSlashPopover"
            ref="slashPopover"
            :items="slashItems"
            :arg-hint-info="slashArgHint"
            @select="selectSlashCommand"
            @dismiss="slashDismissed = true"
          />
          <p v-if="store.slashError" class="attachment-error" data-testid="creator-slash-error" role="status">
            {{ store.slashError }}
          </p>

          <textarea
            ref="composerRef"
            v-model="inputQuery"
            class="composer-textarea"
            data-testid="creator-composer"
            rows="2"
            placeholder="继续补充需求或修改意见，Enter 发送，Shift+Enter 换行…"
            aria-label="输入消息"
            @compositionstart="composerComposing = true"
            @compositionend="composerComposing = false"
            @keydown="onComposerKeydown"
            @paste="onComposerPaste"
          />

          <div class="composer-bottom">
            <button
              type="button"
              class="btn-attach"
              data-testid="creator-attach-btn"
              title="上传图片或文件（支持粘贴或拖拽）"
              aria-label="上传图片或文件"
              :disabled="store.uploadingAttachment"
              @click="triggerFilePicker"
            >
              📎
            </button>
            <div class="composer-submit-group">
              <button
                v-if="!store.working"
                class="btn-send-circle"
                type="submit"
                data-testid="creator-send-btn"
                :disabled="!hasSlashInput && ((!inputQuery.trim() && store.pendingAttachments.length === 0) || store.uploadingAttachment || store.commandPending)"
                :aria-label="slashButtonLabel || '发送消息'"
                :title="slashButtonLabel || '发送'"
              >
                ↑
              </button>
              <template v-else>
                <button
                  v-if="inputQuery.trim()"
                  class="btn-steer"
                  type="button"
                  data-testid="creator-steer-btn"
                  @click="onSteer"
                >
                  {{ slashButtonLabel || '插话' }}
                </button>
                <button
                  class="btn-stop"
                  type="button"
                  data-testid="creator-stop-btn"
                  @click="store.requestStop()"
                >
                  停止
                </button>
              </template>
            </div>
          </div>
        </form>
      </footer>
    </main>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { usePluginsStore } from '@/stores/plugins'
import PluginApprovalCard from './PluginApprovalCard.vue'
import AiMarkdownMessage from '@/components/AiMarkdownMessage.vue'
import AgentAsideOverlay from '@/modules/floating-agent/AgentAsideOverlay.vue'
import AgentQuestionCard from '@/modules/floating-agent/AgentQuestionCard.vue'
import AgentSystemCard from '@/modules/floating-agent/AgentSystemCard.vue'
import AgentTaskActionCard from '@/modules/floating-agent/AgentTaskActionCard.vue'
import SlashCommandPopover from '@/modules/floating-agent/SlashCommandPopover.vue'
import { defaultBaseUrl, resolveAttachmentUrl } from '@/modules/floating-agent/floatingAgentClient'
import { useFloatingAgentStore } from '@/modules/floating-agent/floatingAgentStore'
import { extractPageContextFromRoute } from '@/modules/floating-agent/pageContext'
import {
  filterSlashCommands,
  isSlashInput,
  parseSlashQuery,
  resolveSlashCommand,
  type ResolvedSlashCommand,
  type SlashCommandDefinition,
} from '@/modules/floating-agent/slashCommands'

const store = useFloatingAgentStore()
const route = useRoute()
const plugins = usePluginsStore()
const approvedPluginIds = ref(new Set<string>())
const approvalPlugins = computed(() => plugins.plugins.filter((plugin) =>
  plugin.status === 'PENDING_APPROVAL' || (plugin.status === 'ENABLED' && approvedPluginIds.value.has(plugin.id)),
))

watch(() => store.working, (working, wasWorking) => {
  if (wasWorking && !working) void plugins.loadPlugins({ refresh: true })
})
watch(() => store.sessionId, () => approvedPluginIds.value.clear())

const inputQuery = ref('')
const slashPopover = ref<InstanceType<typeof SlashCommandPopover> | null>(null)
const slashDismissed = ref(false)
const composerComposing = ref(false)
const hasSlashInput = computed(() => isSlashInput(inputQuery.value))
const slashQuery = computed(() => parseSlashQuery(inputQuery.value))
const resolvedSlash = computed(() => resolveSlashCommand(inputQuery.value, store.slashCommands))
const slashItems = computed(() => slashQuery.value
  ? filterSlashCommands(store.slashCommands, slashQuery.value.query)
  : [])
const slashArgHint = computed(() => {
  if (!/^\/\S+[^\S\r\n]/.test(inputQuery.value)) return null
  const def = resolvedSlash.value?.def
  return def?.argHint ? { name: def.name, hint: def.argHint, description: def.description } : null
})
const showSlashPopover = computed(() =>
  !slashDismissed.value && !composerComposing.value && !!(slashQuery.value || slashArgHint.value),
)
const slashButtonLabel = computed(() => {
  if (!hasSlashInput.value) return ''
  return resolvedSlash.value?.def.name === 'btw' ? '旁问' : '执行'
})

watch(inputQuery, () => {
  slashDismissed.value = false
  store.slashError = ''
}, { flush: 'sync' })
const composerRef = ref<HTMLTextAreaElement | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)
const scrollRegion = ref<HTMLElement | null>(null)
let followLatest = true
let lastSent: string | ResolvedSlashCommand = ''

const QUICK_PROMPTS = [
  {
    label: '单词闪卡',
    prompt: '帮我创建一个「单词闪卡」插件，支持正反面翻转记忆、标记掌握状态和每日复习统计。',
  },
  {
    label: '番茄钟计时器',
    prompt: '帮我创建一个「番茄钟计时器」插件，支持 25 分钟专注与 5 分钟休息倒计时，并记录今日完成番茄数。',
  },
  {
    label: '错题统计看板',
    prompt: '帮我创建一个「错题统计看板」插件，按学科和错因分布展示学习薄弱点。',
  },
  {
    label: '嵌入外部网页',
    prompt: '帮我创建一个「嵌入外部网页」插件，支持自定义 URL 并在工作区内安全预览。',
  },
  {
    label: '每日打卡清单',
    prompt: '帮我创建一个「每日打卡清单」插件，支持添加学习任务、勾选完成和连续打卡天数统计。',
  },
] as const

const STARTER_CARDS = [
  {
    title: '体验内置示例（单词闪卡）',
    desc: '翻转闪卡并标记单词掌握度',
    prompt: '请安装内置单词闪卡示例 vocab-flashcards，安装后让我预览和审批。',
  },
  {
    title: '体验内置示例（番茄钟）',
    desc: '计时并查看专注记录',
    prompt: '请安装内置番茄钟示例 pomodoro-timer，安装后让我预览和审批。',
  },
  {
    title: '全栈独立插件',
    desc: '包含前端视图与本地数据存储的完整学习工具',
    prompt: '我想创建一个带本地数据持久化的全栈学习插件，请先和我确认功能细节。',
  },
  {
    title: '外部网页嵌入',
    desc: '将常用文档、题库或工具网站集成到 StudyPilot',
    prompt: '帮我创建一个外部网页嵌入插件，方便我在学习时快速访问指定网站。',
  },
] as const

const isWelcomeState = computed(
  () =>
    store.messages.length === 0 &&
    !store.activeTurn &&
    !store.pendingQuestion &&
    !store.working &&
    approvalPlugins.value.length === 0,
)

watch(isWelcomeState, () => { composerComposing.value = false })

const workingStatusLabel = computed(() => '正在思考与构建…')

const canRetry = computed(() => {
  const err = store.lastError?.toLowerCase() ?? ''
  return !err.includes('api_key') && !err.includes('未配置') && !err.includes('provider')
})

const failureHint = computed(() => {
  if (!store.lastError) return ''
  return `请求失败：${store.lastError}`
})

function attachmentUrl(previewUrl: string) {
  return resolveAttachmentUrl(defaultBaseUrl(), previewUrl)
}

function formatSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function buildContext() {
  return extractPageContextFromRoute({
    path: route.path,
    name: typeof route.name === 'string' ? route.name : undefined,
    params: route.params as Record<string, string | string[]>,
    query: route.query as Record<string, string | string[] | null | undefined>,
  })
}

async function applyPrompt(prompt: string) {
  inputQuery.value = prompt
  await nextTick()
  composerRef.value?.focus()
}

function selectSlashCommand(def: SlashCommandDefinition) {
  void applyPrompt(`/${def.name} `)
}

function handleSlashInput(): boolean {
  if (!hasSlashInput.value) return false
  const command = resolvedSlash.value
  const error = command ? store.commandBlockReason(command) : '未知命令，输入 /help 查看可用命令。'
  if (!command || error) {
    slashDismissed.value = true
    store.slashError = error
    return true
  }

  inputQuery.value = ''
  if (command.def.clientOnly) {
    switch (command.def.name) {
      case 'clear':
        void onNewSession()
        break
      case 'resume':
        void store.toggleHistory()
        break
      case 'file':
        triggerFilePicker()
        break
      case 'stop':
        void store.requestStop()
        break
      default:
        store.slashError = '此命令暂不可用。'
    }
  } else {
    followLatest = true
    store.setPageContext(buildContext())
    if (command.def.kind === 'skill') lastSent = command
    void store.executeSlashCommand(command)
  }
  return true
}

async function onSubmit() {
  if (composerComposing.value || handleSlashInput()) return
  const text = inputQuery.value.trim()
  if ((!text && store.pendingAttachments.length === 0) || store.working || store.uploadingAttachment || store.commandPending) return
  lastSent = text || '请查看我上传的附件。'
  inputQuery.value = ''
  followLatest = true
  store.setPageContext(buildContext())
  const prevLen = store.messages.length
  await store.sendUserMessage(text)
  if (store.messages.length === prevLen && !store.working && store.lastError && !inputQuery.value) {
    inputQuery.value = text
  }
}

async function onSteer() {
  if (composerComposing.value || handleSlashInput()) return
  const text = inputQuery.value.trim()
  if (!text || !store.working) return
  inputQuery.value = ''
  await store.steerUserMessage(text)
}

function onComposerKeydown(event: KeyboardEvent) {
  if (composerComposing.value || event.isComposing || event.keyCode === 229) return
  const enter = event.key === 'Enter'
  if (!(enter && event.shiftKey) && slashPopover.value?.handleKeydown(event)) {
    event.preventDefault()
    event.stopPropagation()
    return
  }
  if (event.key === 'Escape' && store.asideReply) store.dismissAside()
  if (!enter || event.shiftKey) return

  event.preventDefault()
  if (store.working) void onSteer()
  else void onSubmit()
}

function triggerFilePicker() {
  fileInputRef.value?.click()
}

async function onFileSelected(event: Event) {
  const input = event.target as HTMLInputElement | null
  const files = input?.files ? Array.from(input.files) : []
  if (files.length > 0) {
    await store.uploadFiles(files)
  }
  if (input) input.value = ''
}

async function onComposerPaste(event: ClipboardEvent) {
  const files = Array.from(event.clipboardData?.files ?? [])
  if (files.length > 0) {
    event.preventDefault()
    await store.uploadFiles(files)
  }
}

async function onPanelDrop(event: DragEvent) {
  const files = Array.from(event.dataTransfer?.files ?? [])
  if (files.length > 0) {
    await store.uploadFiles(files)
  }
}

function onQuestionRespond(answer: string | string[]) {
  void store.respondToQuestion(answer)
}

async function onRetry() {
  store.lastError = null
  if (lastSent) {
    store.setPageContext(buildContext())
    if (typeof lastSent === 'string') await store.sendUserMessage(lastSent)
    else await store.executeSlashCommand(lastSent)
  } else {
    await store.initSession()
  }
}

async function onNewSession() {
  await store.startNewSession()
  await nextTick()
  composerRef.value?.focus()
}

function onContentScroll() {
  const el = scrollRegion.value
  if (!el) return
  followLatest = el.scrollHeight - el.scrollTop - el.clientHeight < 48
}

watch(
  () => [store.messages.length, store.activeTurn?.textContent, store.working, approvalPlugins.value.length],
  async () => {
    if (!followLatest) return
    await nextTick()
    const el = scrollRegion.value
    if (el) el.scrollTop = el.scrollHeight
  },
)

onMounted(() => {
  store.setPageContext(buildContext())
  void store.initSession()
  void store.loadSlashCommands()
  void plugins.loadPlugins()
})
</script>

<style scoped>
.creator-page {
  min-height: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-canvas, #f8fafc);
  color: var(--text-primary, #0f172a);
}

.creator-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 24px;
  border-bottom: 1px solid var(--border, #e2e8f0);
  background: rgba(255, 255, 255, 0.72);
  backdrop-filter: blur(8px);
}

.topbar-back {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-secondary, #475569);
  text-decoration: none;
}

.topbar-back:hover {
  color: var(--text-primary, #0f172a);
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.topbar-btn {
  padding: 6px 12px;
  border-radius: 8px;
  border: 1px solid var(--border, #e2e8f0);
  background: var(--surface, #ffffff);
  color: var(--text-secondary, #334155);
  font-size: 13px;
  font-weight: 500;
  text-decoration: none;
  cursor: pointer;
}

.topbar-btn:hover {
  background: var(--surface-subtle, #f1f5f9);
}

.creator-history-drawer {
  border-bottom: 1px solid var(--border, #e2e8f0);
  background: var(--surface, #ffffff);
  padding: 10px 24px;
}

.history-drawer-inner {
  max-width: 780px;
  margin: 0 auto;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.history-empty {
  margin: 0;
  font-size: 13px;
  color: var(--text-secondary, #64748b);
}

.history-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 999px;
  border: 1px solid var(--border, #e2e8f0);
  background: var(--surface-subtle, #f8fafc);
  font-size: 13px;
  cursor: pointer;
}

.history-item.is-current {
  border-color: var(--accent, #2563eb);
  color: var(--accent, #2563eb);
}

.history-tag {
  font-size: 11px;
  opacity: 0.8;
}

/* Welcome State */
.creator-welcome {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 20px 48px;
}

.welcome-center {
  width: 100%;
  max-width: 760px;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 14px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  color: var(--accent, #2563eb);
  background: rgba(37, 99, 235, 0.08);
  margin-bottom: 16px;
}

.hero-title {
  margin: 0 0 10px;
  font-size: clamp(24px, 3.2vw, 34px);
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--text-primary, #0f172a);
}

.hero-subtitle {
  margin: 0 0 28px;
  font-size: 15px;
  color: var(--text-secondary, #64748b);
  max-width: 560px;
  line-height: 1.6;
}

/* Floating Rounded Composer */
.composer-box {
  position: relative;
  max-width: 720px;
  width: 100%;
  min-height: 124px;
  border-radius: 20px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--border, #e2e8f0);
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.06);
  padding: 14px 16px 12px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  text-align: left;
}

.composer-box :deep(.slash-popover) {
  position: absolute;
  z-index: 2;
  inset-inline: 16px;
  bottom: 100%;
}

.creator-aside {
  box-sizing: border-box;
  width: 100%;
  max-width: 720px;
  margin: 0 auto 8px;
  text-align: left;
}

.composer-docked {
  min-height: 96px;
  margin: 0 auto;
}

.composer-textarea {
  width: 100%;
  border: none;
  outline: none;
  resize: none;
  background: transparent;
  font-family: inherit;
  font-size: 15px;
  line-height: 1.55;
  color: var(--text-primary, #0f172a);
}

.composer-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
}

.btn-attach {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  border: 1px solid var(--border, #e2e8f0);
  background: var(--surface-subtle, #f8fafc);
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
}

.composer-submit-group {
  display: flex;
  align-items: center;
  gap: 8px;
}

.btn-send-circle {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  border: none;
  background: var(--accent, #2563eb);
  color: #ffffff;
  font-size: 17px;
  font-weight: 700;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.btn-send-circle:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.btn-steer,
.btn-stop {
  padding: 6px 14px;
  border-radius: 999px;
  border: 1px solid var(--border, #e2e8f0);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.btn-steer {
  background: var(--surface, #ffffff);
  color: var(--text-primary, #0f172a);
}

.btn-stop {
  background: #fee2e2;
  border-color: #fecaca;
  color: #b91c1c;
}

.sr-only-file {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
}

/* Quick-prompt pills */
.quick-pills {
  margin-top: 18px;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  max-width: 720px;
}

.quick-pill {
  padding: 7px 14px;
  border-radius: 999px;
  border: 1px solid var(--border, #e2e8f0);
  background: var(--surface, #ffffff);
  color: var(--text-secondary, #334155);
  font-size: 13px;
  cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease;
}

.quick-pill:hover {
  border-color: var(--accent, #2563eb);
  color: var(--accent, #2563eb);
}

/* Starter prompts */
.starter-cards {
  margin-top: 28px;
  width: 100%;
  max-width: 720px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.starter-card {
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid var(--border, #e2e8f0);
  background: rgba(255, 255, 255, 0.72);
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.starter-card:hover {
  border-color: var(--accent, #2563eb);
  background: var(--surface, #ffffff);
}

.starter-card-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary, #0f172a);
}

.starter-card-desc {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  line-height: 1.45;
}

/* Active Chat State */
.creator-active {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.creator-stream-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 24px 20px;
}

.creator-stream {
  max-width: 780px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.message-bubble {
  padding: 12px 16px;
  border-radius: 14px;
  line-height: 1.6;
}

.msg-user {
  align-self: flex-end;
  max-width: 82%;
  background: var(--accent, #2563eb);
  color: #ffffff;
}

.skill-pill {
  display: inline-block;
  border-radius: 999px;
  padding: 2px 7px;
  background: #eef2ff;
  color: #4338ca;
  font: 600 11px/1.4 ui-monospace, monospace;
}

.skill-args {
  margin-top: 4px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.msg-assistant {
  align-self: flex-start;
  width: 100%;
  background: var(--surface, #ffffff);
  border: 1px solid var(--border, #e2e8f0);
}

.creator-docked-footer {
  padding: 12px 20px 20px;
  background: linear-gradient(to top, var(--bg-canvas, #f8fafc) 75%, transparent);
}

.thinking-indicator {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-secondary, #64748b);
}

.thinking-spinner {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  border: 2px solid var(--border, #cbd5e1);
  border-top-color: var(--accent, #2563eb);
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.chat-error-line {
  font-size: 13px;
  color: #b91c1c;
  display: flex;
  align-items: center;
  gap: 10px;
}

.plugin-list-error {
  margin: 8px 24px 0;
}

.btn-retry {
  padding: 4px 10px;
  border-radius: 6px;
  border: 1px solid #fecaca;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 12px;
  text-decoration: none;
  cursor: pointer;
}

.pending-attachments {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.pending-att-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px;
  border-radius: 8px;
  background: var(--surface-subtle, #f1f5f9);
  font-size: 12px;
}

.pending-att-thumb {
  width: 22px;
  height: 22px;
  object-fit: cover;
  border-radius: 4px;
}

.pending-att-remove {
  border: none;
  background: transparent;
  cursor: pointer;
  font-size: 14px;
  line-height: 1;
}

.attachment-error {
  font-size: 12px;
  color: #b91c1c;
  margin-bottom: 6px;
}

.attachment-uploading {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  margin-bottom: 6px;
}

@media (max-width: 720px) {
  .starter-cards {
    grid-template-columns: 1fr;
  }
}
</style>
