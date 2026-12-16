import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createPinia, setActivePinia } from 'pinia'
import FloatingAgentHost from '@/modules/floating-agent/FloatingAgentHost.vue'
import { useFloatingAgentStore } from '@/modules/floating-agent/floatingAgentStore'
import { filterSlashCommands, FALLBACK_SLASH_CATALOG, parseSlashQuery, resolveSlashCommand } from '@/modules/floating-agent/slashCommands'

enableAutoUnmount(afterEach)

const backendCommands = [
  { name: 'btw', category: 'system', execution: 'server', aliases: ['旁问'], description: '临时提问', argumentHint: '问题', requiresArg: true, allowWhileWorking: true },
  { name: 'resume', category: 'system', execution: 'client', aliases: ['历史'], description: '打开历史', allowWhileWorking: true },
  { name: 'review-wrong', category: 'skill', execution: 'server', description: '错题复习', argumentHint: '范围', allowWhileWorking: false },
]

function json(body: unknown) {
  return new Response(JSON.stringify(body))
}

const fetchAgent = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>()
const commandRequests = () => fetchAgent.mock.calls
  .filter(([url, init]) => url.endsWith('/commands') && init?.method === 'POST')
  .map(([, init]) => JSON.parse(String(init?.body)))

function responseFor(url: string, init?: RequestInit): Promise<Response> {
  if (url.endsWith('/settings/key')) return Promise.resolve(json({ configured: false }))
  if (url.endsWith('/sessions')) {
    if (init?.method === 'POST') {
      const first = fetchAgent.mock.calls.filter(([path, request]) => path.endsWith('/sessions') && request?.method === 'POST').length === 1
      return Promise.resolve(json({ session: { sessionId: first ? 's1' : 'new-session' } }))
    }
    return Promise.resolve(json({ sessions: [{ sessionId: 's1', title: '第一条会话' }] }))
  }
  if (url.endsWith('/snapshot')) return Promise.resolve(json({ status: 'READY' }))
  if (url.includes('/events/range')) return Promise.resolve(json({ events: [] }))
  if (url.endsWith('/commands') && init?.method !== 'POST') return Promise.resolve(json({ commands: backendCommands }))
  if (url.endsWith('/commands')) {
    const { command } = JSON.parse(String(init?.body))
    if (command === 'btw') return Promise.resolve(json({ ok: true, command, resultKind: 'aside', text: '这是旁问答案' }))
    if (command === 'compact') return Promise.resolve(json({ ok: true, command, resultKind: 'compaction', compacted: true, summary: '已压缩较早历史', meta: { summarySeq: 12 } }))
    if (command === 'review-wrong') return Promise.resolve(json({ ok: true, command, resultKind: 'skill_turn', status: 'ACCEPTED', turn: { turnId: 'skill-turn' } }))
    return Promise.resolve(json({ ok: true, command, resultKind: 'system_card', title: '查询结果', summary: '摘要', markdown: '**详情**' }))
  }
  return Promise.resolve(json({ ok: true }))
}

beforeEach(() => {
  sessionStorage.clear()
  setActivePinia(createPinia())
  fetchAgent.mockReset().mockImplementation(responseFor)
  vi.stubGlobal('fetch', fetchAgent)
  vi.stubGlobal('EventSource', class extends EventTarget { close() {} })
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

async function openChat() {
  const store = useFloatingAgentStore()
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/', component: { template: '<div />' } },
    { path: '/settings', component: { template: '<div />' } },
  ] })
  await router.push('/')
  const wrapper = mount(FloatingAgentHost, { global: { plugins: [router] } })
  await wrapper.get('[data-testid="floating-agent-trigger"]').trigger('click')
  await flushPromises()
  const composer = wrapper.get('[data-testid="chat-composer"]')
  async function type(value: string) {
    await composer.setValue(value)
    await flushPromises()
  }
  async function submit(value: string) {
    await type(value)
    if (store.working) await wrapper.get('[data-testid="chat-steer-btn"]').trigger('click')
    else await wrapper.get('.input-form').trigger('submit')
    await flushPromises()
  }
  function startTurn() {
    store.applyEvent({ eventId: 'start', sequence: 1, type: 'TURN_STARTED', turnId: 'active-turn' })
  }
  return { wrapper, store, composer, type, submit, startTurn }
}

describe('slash command composer', () => {
  it('parses leading slash, whitespace and Chinese aliases', () => {
    expect(parseSlashQuery('/状态')).toMatchObject({ query: '状态' })
    expect(parseSlashQuery('/btw 问题')).toBeNull()
    expect(parseSlashQuery('用 /help')).toBeNull()
    expect(resolveSlashCommand('/旁问  第一行\n第二行')).toMatchObject({ def: { name: 'btw' }, args: '第一行\n第二行' })
    expect(filterSlashCommands(FALLBACK_SLASH_CATALOG, '错题').map(({ name }) => name)).toEqual(['review-wrong'])
  })

  it('navigates with arrows and Shift+Tab, completes with Tab, and ignores IME keys', async () => {
    const { wrapper, type, composer } = await openChat()
    await type('/')
    expect(wrapper.findAll('[data-testid="slash-group-label"]').map(node => node.text())).toEqual(['命令', '技能'])
    expect(wrapper.findAll('[data-testid="slash-item"]')).toHaveLength(13)
    const active = () => wrapper.get('[aria-selected="true"]').attributes('data-command')
    expect(active()).toBe('btw')
    await composer.trigger('keydown', { key: 'ArrowDown' })
    expect(active()).toBe('resume')
    await composer.trigger('keydown', { key: 'ArrowUp' })
    expect(active()).toBe('btw')
    await composer.trigger('keydown', { key: 'ArrowDown' })
    expect(active()).toBe('resume')
    await composer.trigger('keydown', { key: 'Tab', shiftKey: true })
    expect(active()).toBe('btw')
    await type('/旁')
    await composer.trigger('keydown', { key: 'Tab', isComposing: true })
    expect((composer.element as HTMLTextAreaElement).value).toBe('/旁')
    await composer.trigger('keydown', { key: 'Enter', isComposing: true })
    expect((composer.element as HTMLTextAreaElement).value).toBe('/旁')
    await composer.trigger('keydown', { key: 'Tab' })
    expect((composer.element as HTMLTextAreaElement).value).toBe('/btw ')
    expect(wrapper.get('[data-testid="slash-arg-hint"]').text()).toContain('问题')
    await composer.trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[data-testid="slash-arg-hint"]').exists()).toBe(false)
    await type('/com')
    await composer.trigger('keydown', { key: 'Tab' })
    await flushPromises()
    expect((composer.element as HTMLTextAreaElement).value).toBe('/compact ')
    expect(commandRequests()).toEqual([])
  })

  it('uses the fallback directory when the service catalog is unavailable', async () => {
    const { wrapper, type, composer, startTurn } = await openChat()
    fetchAgent.mockRejectedValueOnce(new Error('目录暂不可用'))
    await type('/费用')
    expect(wrapper.get('[data-testid="slash-item"]').attributes('data-command')).toBe('cost')
    startTurn()
    await type('/旁问 一个问题')
    expect(wrapper.get('[data-testid="chat-steer-btn"]').text()).toBe('旁问')
    await composer.trigger('keydown.enter')
    await flushPromises()
    expect(wrapper.get('[data-testid="agent-aside-content"]').text()).toContain('这是旁问答案')
  })

  it('keeps a working aside outside scroll history, closes it, and ignores a late reply after switching', async () => {
    const { wrapper, store, composer, submit, startTurn } = await openChat()
    startTurn()
    await submit('/旁问 还有多久')
    expect(commandRequests()).toEqual([{ command: 'btw', args: '还有多久' }])
    expect(wrapper.get('[data-testid="agent-aside-overlay"]').text()).toContain('这是旁问答案')
    expect(wrapper.get('[data-testid="panel-scroll"]').text()).not.toContain('这是旁问答案')
    expect(store.messages).toEqual([])
    expect(store.working).toBe(true)
    await composer.trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[data-testid="agent-aside-overlay"]').exists()).toBe(false)
    await submit('/btw 再问一次')
    await wrapper.get('[data-testid="agent-aside-close"]').trigger('click')
    expect(wrapper.find('[data-testid="agent-aside-overlay"]').exists()).toBe(false)

    let resolve!: (response: Response) => void
    fetchAgent.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    await submit('/btw 迟到回复')
    expect(wrapper.get('[data-testid="agent-aside-overlay"]').text()).toContain('正在生成旁问回复')
    await store.switchSession('s2')
    resolve(json({ resultKind: 'aside', command: 'btw', text: '迟到的旁问答案' }))
    await flushPromises()
    expect(wrapper.find('[data-testid="agent-aside-overlay"]').exists()).toBe(false)
    expect(store.sessionId).toBe('s2')
  })

  it('runs compact when idle and blocks it during a turn without steering', async () => {
    const { wrapper, store, submit, startTurn } = await openChat()
    await submit('/compact')
    expect(wrapper.get('[data-command="compact"]').text()).toContain('已压缩较早历史')
    store.applyEvent({ eventId: 'compact', sequence: 1, type: 'PROGRESS', payload: { stage: 'compaction', summary: '自动压缩摘要' } })
    await flushPromises()
    expect(wrapper.get('[data-testid="panel-scroll"]').text()).toContain('自动压缩摘要')
    startTurn()
    await submit('/compact')
    expect(wrapper.get('[data-testid="slash-error"]').text()).toContain('当前对话正在工作')
    expect(commandRequests()).toEqual([{ command: 'compact', args: '' }])
    expect(fetchAgent.mock.calls.some(([url]) => url.endsWith('/steer'))).toBe(false)
  })

  it('shows a system card when compact leaves the history unchanged', async () => {
    const { wrapper, submit } = await openChat()
    fetchAgent.mockImplementationOnce(responseFor).mockResolvedValueOnce(json({
      ok: true,
      command: 'compact',
      resultKind: 'compaction',
      compacted: false,
      summary: '当前对话历史较短，暂无需压缩。',
    }))

    await submit('/compact')

    expect(wrapper.get('[data-testid="agent-system-card"][data-command="compact"]').text())
      .toContain('当前对话历史较短，暂无需压缩。')
    expect(wrapper.find('[data-testid="slash-error"]').exists()).toBe(false)
  })

  it('shows the backend message when a slash command receives HTTP 502', async () => {
    const { wrapper, submit } = await openChat()
    fetchAgent.mockImplementationOnce(responseFor).mockResolvedValueOnce(new Response(JSON.stringify({
      code: 'UPSTREAM_FAILED',
      message: '上游模型调用失败',
    }), { status: 502, statusText: 'Bad Gateway' }))

    await submit('/compact')

    const error = wrapper.get('[data-testid="slash-error"]').text()
    expect(error).toContain('上游模型调用失败')
    expect(error).not.toContain('Bad Gateway')
  })

  it.each(['SSE', 'HTTP'])('shows one compact card when %s arrives first', async first => {
    const { wrapper, store, submit } = await openChat()
    const progress = () => store.applyEvent({
      eventId: 'evt-demo-compact-12',
      sequence: 1,
      type: 'PROGRESS',
      payload: { stage: 'compaction', details: { summary: '压缩后的上下文' } },
    })
    if (first === 'SSE') {
      let resolve!: (response: Response) => void
      fetchAgent.mockImplementationOnce(responseFor).mockImplementationOnce(() => new Promise(done => { resolve = done }))
      await submit('/compact')
      progress()
      resolve(json({ resultKind: 'compaction', compacted: true, summary: '已压缩较早历史', meta: { summarySeq: 12 } }))
    } else {
      await submit('/compact')
      progress()
    }
    await flushPromises()
    const cards = wrapper.findAll('.agent-system-card[data-command="compact"]')
    expect(cards).toHaveLength(1)
    expect(cards[0]?.text()).toContain(first === 'SSE' ? '压缩后的上下文' : '已压缩较早历史')
  })

  it.each(['status', 'context', 'cost', 'help'])('renders and dismisses the /%s card during a turn', async command => {
    const { wrapper, submit, startTurn } = await openChat()
    startTurn()
    await submit('/' + command)
    const card = wrapper.get('[data-testid="agent-system-card"]')
    expect(card.attributes('data-command')).toBe(command)
    expect(card.get('strong').text()).toBe('详情')
    await card.get('[data-testid="agent-system-card-close"]').trigger('click')
    expect(wrapper.find('[data-testid="agent-system-card"]').exists()).toBe(false)
  })

  it('routes file, resume, stop and clear through their client actions', async () => {
    const { wrapper, store, submit, startTurn } = await openChat()
    startTurn()
    const picker = vi.spyOn(wrapper.get('[data-testid="chat-file-input"]').element as HTMLInputElement, 'click')
    await submit('/file')
    expect(picker).toHaveBeenCalledTimes(1)
    await submit('/历史')
    expect(store.sessionHistory[0]?.title).toBe('第一条会话')
    await submit('/stop')
    expect(store.stopRequested).toBe(true)
    expect(fetchAgent.mock.calls.some(([url]) => url.endsWith('/sessions/s1/stop'))).toBe(true)
    await submit('/clear')
    expect(store.sessionId).toBe('new-session')
    expect(commandRequests()).toEqual([])
  })

  it('starts a skill with a command message ID and displays its compact pill', async () => {
    const { wrapper, store, submit } = await openChat()
    await submit('/review-wrong 代数')
    const bubble = wrapper.get('.msg-user')
    expect(bubble.get('[data-testid="agent-skill-pill"]').text()).toBe('⚡ /review-wrong')
    expect(bubble.get('[data-testid="agent-skill-args"]').text()).toBe('代数')
    expect(commandRequests()).toEqual([{ command: 'review-wrong', args: '代数', messageId: expect.stringMatching(/^msg-/), clientContext: { route: '/', routeKey: 'dashboard', entityType: 'dashboard' } }])
    expect(store.working).toBe(true)
  })

  it('preserves the last regular message for retry after controls and a working aside', async () => {
    const { wrapper, store, submit, startTurn } = await openChat()
    await submit('请帮我复习代数')
    startTurn()
    await submit('/btw 一个问题')
    await submit('/status')
    store.applyEvent({ eventId: 'failed', sequence: 2, type: 'TURN_FINISHED', turnId: 'active-turn', payload: { endReason: 'FAILED' } })
    await flushPromises()
    await wrapper.get('[data-testid="chat-retry-btn"]').trigger('click')
    await flushPromises()
    const prompts = fetchAgent.mock.calls.filter(([url]) => url.endsWith('/prompt'))
    expect(prompts.map(([, init]) => JSON.parse(String(init?.body)).prompt.content)).toEqual(['请帮我复习代数', '请帮我复习代数'])
  })
})
