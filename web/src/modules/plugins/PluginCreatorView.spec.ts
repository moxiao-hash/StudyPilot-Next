import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { reactive } from 'vue'
import PluginCreatorView from './PluginCreatorView.vue'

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
  messages: [] as Array<{ role: 'user' | 'assistant'; content: string; attachments?: any[] }>,
  activeTurn: null as null | { textContent: string; statusText?: string },
  pendingQuestion: null as any,
  questionSubmitting: false,
  taskActions: [] as any[],
  taskActionBusy: {} as Record<string, boolean>,
  lastError: null as string | null,
  pendingAttachments: [] as any[],
  uploadingAttachment: false,
  attachmentError: null as string | null,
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
    vi.clearAllMocks()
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

    wrapper.unmount()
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

    wrapper.unmount()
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

    wrapper.unmount()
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

    wrapper.unmount()
  })
})
