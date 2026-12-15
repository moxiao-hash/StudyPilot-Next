import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { pluginsApi, type UserPlugin } from '@/services/current/plugins'
import PluginHostView from './PluginHostView.vue'

vi.mock('@/services/current/plugins', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/services/current/plugins')>(),
  pluginsApi: { frontend: vi.fn(), invoke: vi.fn(), list: vi.fn() },
}))

const resolveResult = { status: 200, body: { cards: [] }, headers: {}, logs: [] }
let wrapper: VueWrapper | undefined

async function mountHostedPlugin() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/plugins', name: 'plugins', component: { template: '<div />' } },
      { path: '/plugins/:pluginId/view', name: 'plugin-view', component: PluginHostView },
    ],
  })
  await router.push('/plugins/plugin-a/view')
  wrapper = mount(PluginHostView, { attachTo: document.body, global: {
    plugins: [createPinia(), router],
  } })
  await flushPromises()
  return { wrapper, router }
}

const flashcards: UserPlugin = {
  id: 'plugin-a', slug: 'vocab-flashcards', name: '单词闪卡', icon: '🃏', version: '1.0.0',
  description: '间隔复习', pluginType: 'FULLSTACK_SANDBOX', status: 'ENABLED',
  createdAt: '2026-12-13', updatedAt: '2026-12-13',
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(pluginsApi.list).mockResolvedValue([flashcards])
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

describe('PluginHostView', () => {
  it('renders an opaque-origin iframe and processes only messages from that frame', async () => {
    vi.mocked(pluginsApi.frontend).mockResolvedValue({ mode: 'IFRAME_BUNDLE', html: '<h1>Flashcards</h1>' })
    vi.mocked(pluginsApi.invoke).mockResolvedValue(resolveResult)
    const { wrapper } = await mountHostedPlugin()
    const header = wrapper.get('.plugin-host-header')
    expect(header.get('h1').text()).toBe('单词闪卡')
    expect(header.get('.badge-success').text()).toBe('已启用')
    expect(header.get('a').attributes('href')).toBe('/plugins')
    expect(header.get('a').text()).toBe('← 返回插件中心')
    expect(header.find('a[target="_blank"]').exists()).toBe(false)
    const frame = wrapper.get<HTMLIFrameElement>('iframe')
    const srcdoc = frame.element.srcdoc
    expect(frame.attributes('sandbox')).toBe('allow-scripts')
    expect(frame.attributes('referrerpolicy')).toBe('no-referrer')
    expect(srcdoc.indexOf('Content-Security-Policy')).toBeLessThan(srcdoc.indexOf('<h1>'))
    expect(srcdoc).toContain("default-src 'none'")
    expect(srcdoc).toContain('window.StudyPilotPlugin')

    const channel = /const token = "([a-f0-9]+)"/.exec(srcdoc)?.[1]
    expect(channel).toHaveLength(32)
    const port = { postMessage: vi.fn(), close: vi.fn() } as unknown as MessagePort
    const data = {
      type: 'studypilot:plugin:invoke', channel, id: '1', method: 'GET', path: '/cards',
      payload: { due: true },
    }
    const dispatch = (source: MessageEventSource | null, origin: string, message = data) => {
      window.dispatchEvent(new MessageEvent('message', { source, origin, data: message, ports: [port] }))
    }
    dispatch(window, 'null')
    dispatch(frame.element.contentWindow, window.location.origin)
    dispatch(frame.element.contentWindow, 'null', { ...data, channel: 'unknown' })
    expect(pluginsApi.invoke).not.toHaveBeenCalled()

    dispatch(frame.element.contentWindow, 'null', { ...data, path: '/cards/../stats' })
    expect(port.postMessage).toHaveBeenCalledWith({ error: '插件请求的方法或路径无效' })
    expect(pluginsApi.invoke).not.toHaveBeenCalled()
    dispatch(frame.element.contentWindow, 'null')
    await flushPromises()
    expect(pluginsApi.invoke).toHaveBeenCalledWith('plugin-a', {
      method: 'GET', path: '/cards', query: { due: true },
    })
    expect(port.postMessage).toHaveBeenLastCalledWith({ result: resolveResult })
    expect(port.close).toHaveBeenCalledTimes(2)
  })

  it('drops a slow frontend payload when navigating to another plugin', async () => {
    vi.mocked(pluginsApi.list).mockResolvedValue([
      flashcards,
      { ...flashcards, id: 'plugin-b', name: '外部工具', pluginType: 'EXTERNAL_EMBED', status: 'PENDING_APPROVAL' },
    ])
    let resolveOld!: (value: { mode: 'IFRAME_BUNDLE'; html: string }) => void
    vi.mocked(pluginsApi.frontend)
      .mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve }))
      .mockResolvedValueOnce({ mode: 'EXTERNAL_EMBED', externalUrl: 'https://example.test/' })
    const { wrapper, router } = await mountHostedPlugin()
    await router.push('/plugins/plugin-b/view')
    await flushPromises()
    resolveOld({ mode: 'IFRAME_BUNDLE', html: '<p>previous plugin</p>' })
    await flushPromises()
    expect(wrapper.get('iframe').attributes('src')).toBe('https://example.test/')
    expect(wrapper.get('iframe').attributes('srcdoc')).toBeUndefined()
    const header = wrapper.get('.plugin-host-header')
    expect(header.get('h1').text()).toBe('外部工具')
    expect(header.get('.badge-warning').text()).toBe('待审批')
    expect(header.get('a[target="_blank"]').attributes()).toMatchObject({
      href: 'https://example.test/', target: '_blank', rel: 'noopener noreferrer',
    })
  })

  it.each(['http://example.test/', 'javascript:alert(1)', 'https://user@example.test/'])(
    'blocks external embed %s', async (externalUrl) => {
      vi.mocked(pluginsApi.frontend).mockResolvedValue({ mode: 'EXTERNAL_EMBED', externalUrl })
      const { wrapper } = await mountHostedPlugin()
      expect(wrapper.find('iframe').exists()).toBe(false)
      expect(wrapper.find('a[target="_blank"]').exists()).toBe(false)
      expect(wrapper.get('[role="alert"]').text()).toContain('有效的前端入口')
    },
  )
})
