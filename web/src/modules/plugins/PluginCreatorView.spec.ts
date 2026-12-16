import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { reactive } from 'vue'
import { pluginsApi, type PluginDetail } from '@/services/current/plugins'
import PluginCreatorView from './PluginCreatorView.vue'
import type { ChatMessage } from '@/modules/floating-agent/floatingAgentStore'
import { FALLBACK_SLASH_CATALOG, type ResolvedSlashCommand } from '@/modules/floating-agent/slashCommands'

enableAutoUnmount(afterEach)

const mockStore = reactive({
  open: false,
  working: false,
  restarting: false,
  showHistory: false,
  sessionId: 'sess-1',
  sessionHistory: [
    { sessionId: 'sess-1', title: '单词闪卡插件' },
    { sessionId: 'sess-2', title: '番茄钟插件' },
  ],
  messages: [] as ChatMessage[],
  activeTurn: null as null | { textContent: string; statusText?: string },
  pendingQuestion: null as any,
  questionSubmitting: false,
  taskActions: [] as any[],
  taskActionBusy: {} as Record<string, boolean>,
  lastError: null as string | null,
  pendingAttachments: [] as any[],
  uploadingAttachment: false,
  attachmentError: null as string | null,
  slashCommands: FALLBACK_SLASH_CATALOG,
  slashError: '',
  commandPending: false,
  asideReply: null as { question: string; content: string; streaming: boolean } | null,
  loadSlashCommands: vi.fn(async () => {}),
  commandBlockReason: vi.fn(({ def, args }: ResolvedSlashCommand) => {
    if (def.requiresArgs && !args) return `请输入 /${def.name} 的参数。`
    return mockStore.working && !def.allowWhileWorking ? `请稍后执行 /${def.name}。` : ''
  }),
  executeSlashCommand: vi.fn(async ({ def, args }: ResolvedSlashCommand) => {
    if (def.name === 'btw') {
      mockStore.asideReply = { question: args, content: '旁问答复', streaming: false }
    } else if (def.kind === 'skill') {
      mockStore.messages.push({ role: 'user', content: `/${def.name} ${args}`, skill: { name: def.name, args } })
    } else {
      mockStore.messages.push({ role: 'system', id: mockStore.messages.length, command: def.name, content: '命令结果' })
    }
  }),
  dismissAside: vi.fn(() => { mockStore.asideReply = null }),
  dismissSystemMessage: vi.fn((id: number) => {
    mockStore.messages = mockStore.messages.filter(msg => msg.role !== 'system' || msg.id !== id)
  }),
  initSession: vi.fn(async () => {}),
  setPageContext: vi.fn(),
  toggleHistory: vi.fn(() => {
    mockStore.showHistory = !mockStore.showHistory
  }),
  switchSession: vi.fn(async (id: string) => {
    mockStore.sessionId = id
  }),
  startNewSession: vi.fn(async () => {
    mockStore.messages = []
    mockStore.activeTurn = null
  }),
  sendUserMessage: vi.fn(async (text: string) => {
    mockStore.messages.push({ role: 'user', content: text })
  }),
  steerUserMessage: vi.fn(async () => {}),
  requestStop: vi.fn(async () => {}),
  uploadFiles: vi.fn(async () => {}),
  removePendingAttachment: vi.fn(),
  respondToQuestion: vi.fn(async () => {}),
  updateTaskAction: vi.fn(async () => {}),
})

vi.mock('@/modules/floating-agent/floatingAgentStore', () => ({
  useFloatingAgentStore: () => mockStore,
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({
    path: '/plugins/create',
    name: 'plugin-creator',
    params: {},
    query: {},
  }),
  RouterLink: {
    props: ['to'],
    template: '<a :href="to"><slot /></a>',
  },
}))

vi.mock('@/components/AiMarkdownMessage.vue', () => ({
  default: {
    props: ['content'],
    template: '<div class="ai-markdown">{{ content }}</div>',
  },
}))

describe('PluginCreatorView', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    mockStore.working = false
    mockStore.showHistory = false
    mockStore.messages = []
    mockStore.activeTurn = null
    mockStore.pendingQuestion = null
    mockStore.lastError = null
    mockStore.pendingAttachments = []
    mockStore.asideReply = null
    mockStore.slashError = ''
    vi.restoreAllMocks()
    vi.clearAllMocks()
    vi.spyOn(pluginsApi, 'list').mockResolvedValue([])
  })

  async function mountCreator() {
    const wrapper = mount(PluginCreatorView, {
      attachTo: document.body,
      global: {
        stubs: {
          RouterLink: {
            props: ['to'],
            template: '<a :href="to"><slot /></a>',
          },
        },
      },
    })
    await vi.dynamicImportSettled()
    await flushPromises()
    return wrapper
  }

  it('renders centered hero welcome state when conversation is empty', async () => {
    const wrapper = await mountCreator()

    expect(wrapper.find('[data-testid="creator-welcome-state"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('✨ 创造模式')
    expect(wrapper.text()).toContain('与 Agent 对话，创造你的专属插件')
    expect(wrapper.find('[data-testid="creator-composer"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="creator-quick-pills"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="creator-starter-cards"]').exists()).toBe(true)
  })

  it('shows the API Key hint and settings link in the welcome state', async () => {
    const wrapper = await mountCreator()
    mockStore.lastError = '官方 Key 未配置'
    await flushPromises()

    const errorLine = wrapper.get('[data-testid="creator-welcome-state"] [data-testid="creator-error-line"]')
    expect(errorLine.isVisible()).toBe(true)
    expect(errorLine.text()).toContain('当前模型尚未配置 API Key，请先到「设置 → AI 与连接」填写并保存。')
    const settingsLink = errorLine.get('a')
    expect(settingsLink.text()).toBe('去设置')
    expect(settingsLink.attributes('href')).toBe('/settings?section=ai')
  })

  it('keeps the composer text when a send fails before starting', async () => {
    mockStore.sendUserMessage.mockImplementationOnce(async () => {
      mockStore.lastError = '官方 Key 未配置'
    })
    const wrapper = await mountCreator()
    const composer = wrapper.get<HTMLTextAreaElement>('[data-testid="creator-composer"]')

    await composer.setValue('帮我做一个番茄钟插件')
    await wrapper.get('[data-testid="creator-composer-box"]').trigger('submit')
    await flushPromises()

    expect(composer.element.value).toBe('帮我做一个番茄钟插件')
  })

  it.each([
    ['体验内置示例（单词闪卡）', 'vocab-flashcards'],
    ['体验内置示例（番茄钟）', 'pomodoro-timer'],
  ])('fills the starter prompt for %s', async (title, code) => {
    const wrapper = await mountCreator()
    const starter = wrapper.findAll('[data-testid="creator-starter-cards"] button')
      .find(button => button.text().includes(title))
    expect(starter).toBeDefined()
    await starter!.trigger('click')
    expect(wrapper.get<HTMLTextAreaElement>('[data-testid="creator-composer"]').element.value).toContain(code)
  })

  it('refreshes after a turn and keeps the approved plugin available to open', async () => {
    const plugin: PluginDetail = {
      id: 'timer', slug: 'pomodoro-timer', name: '番茄钟', version: '1.0.0', icon: '⏱',
      description: '记录专注', pluginType: 'FULLSTACK_SANDBOX', status: 'PENDING_APPROVAL',
      createdAt: '', updatedAt: '', manifest: {}, verificationLog: { ok: true, warnings: [], errors: [] },
      auditLogs: [],
    }
    const list = vi.mocked(pluginsApi.list).mockResolvedValueOnce([]).mockResolvedValueOnce([plugin])
    vi.spyOn(pluginsApi, 'detail').mockResolvedValue(plugin)
    vi.spyOn(pluginsApi, 'transition').mockResolvedValue({ ...plugin, status: 'ENABLED' })
    const wrapper = await mountCreator()

    mockStore.working = true
    await flushPromises()
    expect(wrapper.find('[data-testid="plugin-approval-card"]').exists()).toBe(false)
    mockStore.messages.push({ role: 'assistant', content: '插件待审批。' })
    mockStore.working = false
    await flushPromises()

    expect(list).toHaveBeenCalledTimes(2)
    const card = wrapper.get('[data-testid="plugin-approval-card"]')
    expect(card.text()).toContain('番茄钟')
    await card.get('[data-testid="plugin-approval-approve"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="plugin-approval-card"]').text()).toContain('立即打开')
  })

  it('fills composer and focuses it when clicking a quick-prompt pill', async () => {
    const wrapper = await mountCreator()

    const pill = wrapper.find('[data-testid="quick-pill-单词闪卡"]')
    expect(pill.exists()).toBe(true)
    await pill.trigger('click')
    await flushPromises()

    const composer = wrapper.find('[data-testid="creator-composer"]').element as HTMLTextAreaElement
    expect(composer.value).toContain('单词闪卡')
    expect(document.activeElement).toBe(composer)
  })

  it('sends a message via useFloatingAgentStore and switches to active conversation view', async () => {
    const wrapper = await mountCreator()

    const composer = wrapper.find('[data-testid="creator-composer"]')
    await composer.setValue('帮我做一个番茄钟插件')
    await wrapper.find('[data-testid="creator-composer-box"]').trigger('submit')
    await flushPromises()

    expect(mockStore.sendUserMessage).toHaveBeenCalledTimes(1)
    expect(mockStore.sendUserMessage.mock.calls[0][0]).toBe('帮我做一个番茄钟插件')
    expect(wrapper.find('[data-testid="creator-active-state"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="creator-welcome-state"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('帮我做一个番茄钟插件')
  })

  it('supports history drawer toggle, session switch, and new session', async () => {
    mockStore.messages = [{ role: 'user', content: '已有对话' }]
    const wrapper = await mountCreator()

    await wrapper.find('[data-testid="creator-history-btn"]').trigger('click')
    expect(mockStore.toggleHistory).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="creator-history-list"]').exists()).toBe(true)

    const items = wrapper.findAll('[data-testid="creator-history-item"]')
    expect(items.length).toBe(2)
    await items[1].trigger('click')
    expect(mockStore.switchSession).toHaveBeenCalledWith('sess-2')

    await wrapper.find('[data-testid="creator-new-session-btn"]').trigger('click')
    expect(mockStore.startNewSession).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="creator-welcome-state"]').exists()).toBe(true)
  })
  it('loads the catalog and shows commands and skills from the fallback in welcome mode', async () => {
    const wrapper = await mountCreator()
    expect(mockStore.loadSlashCommands).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-testid="creator-welcome-state"]').exists()).toBe(true)

    await wrapper.get('[data-testid="creator-composer"]').setValue('/')

    const popover = wrapper.get('[data-testid="slash-popover"]')
    expect(popover.findAll('[data-testid="slash-group-label"]').map(group => group.text())).toEqual(['命令', '技能'])
  })

  it('filters by Chinese alias and selects by keyboard after IME composition', async () => {
    const wrapper = await mountCreator()
    const composer = wrapper.get<HTMLTextAreaElement>('[data-testid="creator-composer"]')
    await composer.setValue('/')
    await composer.trigger('compositionstart')
    await composer.trigger('keydown', { key: 'Enter', isComposing: true })
    expect(composer.element.value).toBe('/')
    expect(wrapper.find('[data-testid="slash-popover"]').exists()).toBe(false)
    await composer.trigger('compositionend')

    await composer.setValue('/错题')
    expect(wrapper.findAll('[data-testid="slash-item"]').map(item => item.text())).toEqual([expect.stringContaining('/review-wrong')])
    await composer.trigger('keydown', { key: 'Tab' })
    await composer.trigger('keydown', { key: 'Enter' })
    expect(composer.element.value).toBe('/review-wrong ')
    expect(mockStore.executeSlashCommand).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="slash-arg-hint"]').text()).toContain('[范围]')
    await composer.setValue('/review-wrong 数学')
    await composer.trigger('keydown', { key: 'Enter' })
    expect(wrapper.get('[data-testid="creator-skill-pill"]').text()).toBe('⚡ /review-wrong')
    expect(wrapper.get('[data-testid="creator-skill-args"]').text()).toBe('数学')
  })

  it.each([false, true])('shows and dismisses a side reply with working=%s', async (working) => {
    mockStore.working = working
    const wrapper = await mountCreator()
    const composer = wrapper.get('[data-testid="creator-composer"]')
    await composer.setValue('/旁问 现在到哪了')
    if (working) {
      const button = wrapper.get('[data-testid="creator-steer-btn"]')
      expect(button.text()).toBe('旁问')
      await button.trigger('click')
    } else {
      await composer.trigger('keydown', { key: 'Enter' })
    }

    expect(mockStore.setPageContext).toHaveBeenCalledTimes(2)
    expect(mockStore.setPageContext.mock.invocationCallOrder[1]).toBeLessThan(mockStore.executeSlashCommand.mock.invocationCallOrder[0])
    expect(mockStore.executeSlashCommand).toHaveBeenCalledWith(expect.objectContaining({
      def: expect.objectContaining({ name: 'btw' }),
      args: '现在到哪了',
    }))
    expect(mockStore.steerUserMessage).not.toHaveBeenCalled()
    expect(mockStore.sendUserMessage).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="agent-aside-overlay"]').text()).toContain('旁问答复')
    await wrapper.get('[data-testid="agent-aside-close"]').trigger('click')
    expect(wrapper.find('[data-testid="agent-aside-overlay"]').exists()).toBe(false)
  })

  it('shows dismissible system results and completes commands in the docked composer', async () => {
    const wrapper = await mountCreator()
    await wrapper.get('[data-testid="creator-composer"]').setValue('/help')
    await wrapper.get('[data-testid="creator-composer-box"]').trigger('submit')

    const docked = wrapper.get('[data-testid="creator-active-state"] .composer-docked')
    const composer = docked.get('[data-testid="creator-composer"]')
    await composer.setValue('/')
    expect(docked.find('[data-testid="slash-popover"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="agent-system-card"]').text()).toContain('/help')

    mockStore.working = true
    await composer.setValue('/状态')
    const executeButton = docked.get('[data-testid="creator-steer-btn"]')
    expect(executeButton.text()).toBe('执行')
    await executeButton.trigger('click')
    const cards = wrapper.findAll('[data-testid="agent-system-card"]')
    expect(cards.map(card => card.text())).toEqual([expect.stringContaining('/help'), expect.stringContaining('/status')])
    await cards[0].get('[data-testid="agent-system-card-close"]').trigger('click')
    expect(wrapper.get('[data-testid="agent-system-card"]').text()).toContain('/status')
  })

  it.each([
    ['/clear', 'startNewSession'],
    ['/resume', 'toggleHistory'],
    ['/stop', 'requestStop'],
  ] as const)('dispatches %s to the client action', async (command, action) => {
    const wrapper = await mountCreator()
    await wrapper.get('[data-testid="creator-composer"]').setValue(command)
    await wrapper.get('[data-testid="creator-composer-box"]').trigger('submit')

    expect(mockStore[action]).toHaveBeenCalledOnce()
    expect(mockStore.executeSlashCommand).not.toHaveBeenCalled()
    expect(mockStore.sendUserMessage).not.toHaveBeenCalled()
  })

  it('opens the attachment picker for /file', async () => {
    const wrapper = await mountCreator()
    const click = vi.spyOn(wrapper.get<HTMLInputElement>('[data-testid="creator-file-input"]').element, 'click')
    await wrapper.get('[data-testid="creator-composer"]').setValue('/file')
    await wrapper.get('[data-testid="creator-composer-box"]').trigger('submit')
    expect(click).toHaveBeenCalledOnce()
    expect(mockStore.executeSlashCommand).not.toHaveBeenCalled()
  })

  it.each(['/compact', '/未知命令'])('blocks %s from steering while working', async (command) => {
    mockStore.working = true
    const wrapper = await mountCreator()
    const composer = wrapper.get<HTMLTextAreaElement>('[data-testid="creator-composer"]')
    await composer.setValue(command)
    await wrapper.get('[data-testid="creator-steer-btn"]').trigger('click')
    expect(wrapper.get('[data-testid="creator-slash-error"]').text()).toBeTruthy()
    expect(composer.element.value).toBe(command)
    expect(mockStore.steerUserMessage).not.toHaveBeenCalled()
    expect(mockStore.executeSlashCommand).not.toHaveBeenCalled()
  })

  it('retries the last chat message after a control command and a side reply', async () => {
    const wrapper = await mountCreator()
    const submit = async (text: string) => {
      await wrapper.get('[data-testid="creator-composer"]').setValue(text)
      await wrapper.get('[data-testid="creator-composer-box"]').trigger('submit')
    }
    await submit('创建闪卡')
    await submit('/resume')
    await submit('/help')
    await submit('/btw 进度如何')
    mockStore.lastError = '连接中断'
    await flushPromises()
    await wrapper.get('[data-testid="creator-retry-btn"]').trigger('click')

    expect(mockStore.sendUserMessage.mock.calls).toEqual([['创建闪卡'], ['创建闪卡']])
  })
})
