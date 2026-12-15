import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { pluginsApi, type PluginDetail } from '@/services/current/plugins'
import PluginManagerView from './PluginManagerView.vue'

vi.mock('@/services/current/plugins', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/services/current/plugins')>(),
  pluginsApi: {
    coreCapabilities: vi.fn(), list: vi.fn(), detail: vi.fn(), install: vi.fn(),
    installExample: vi.fn(), transition: vi.fn(), uninstall: vi.fn(),
  },
}))

const example: PluginDetail = {
  id: 'example', slug: 'vocab-flashcards', name: '单词闪卡', version: '1.0.0',
  description: '按间隔复习', icon: '🃏', pluginType: 'FULLSTACK_SANDBOX',
  status: 'PENDING_APPROVAL', createdAt: '2026-12-13', updatedAt: '2026-12-13',
  manifest: { permissions: { storage: 'isolated-sqlite', network: 'none' } },
  verificationLog: { ok: true, errors: [], warnings: [] },
  auditLogs: [{ id: 'log', action: 'INSTALL', status: 'SUCCESS', detail: null, createdAt: '2026-12-13' }],
}
let wrapper: VueWrapper

async function mountManager() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/plugins', name: 'plugins', component: PluginManagerView },
      { path: '/plugins/create', name: 'plugin-creator', component: { template: '<div />' } },
      { path: '/plugins/:pluginId/view', name: 'plugin-view', component: { template: '<div />' } },
    ],
  })
  await router.push('/plugins')
  wrapper = mount(PluginManagerView, { global: { plugins: [createPinia(), router] } })
  await flushPromises()
}

function button(label: string) {
  const item = wrapper.findAll('button').find((candidate) => candidate.text() === label)
  if (!item) throw new Error(`Missing button: ${label}`)
  return item
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(pluginsApi.coreCapabilities).mockResolvedValue([
    { id: 'study', name: '学习路线', description: '查看主干学习路线' },
  ])
  vi.mocked(pluginsApi.list).mockResolvedValue([])
})
afterEach(() => wrapper?.unmount())

describe('PluginManagerView', () => {
  it('shows capabilities and manages the example from install through uninstall', async () => {
    vi.mocked(pluginsApi.installExample).mockResolvedValue(example)
    vi.mocked(pluginsApi.detail).mockResolvedValue(example)
    vi.mocked(pluginsApi.transition)
      .mockResolvedValueOnce({ ...example, status: 'ENABLED' })
      .mockResolvedValueOnce({ ...example, status: 'DISABLED' })
      .mockResolvedValueOnce({ ...example, status: 'ENABLED' })
    vi.mocked(pluginsApi.uninstall).mockResolvedValue(undefined)
    await mountManager()

    const core = wrapper.get('[aria-labelledby="core-title"]')
    expect(core.text()).toContain('学习路线')
    expect(core.findAll('button, a')).toHaveLength(0)
    expect(core.get('[title="查看主干学习路线"]').text()).toBe('学习路线')
    expect(wrapper.get('.page-header .page-title').text()).toBe('插件中心')
    expect(wrapper.findAll('.page > section').map((section) => section.attributes('aria-labelledby')))
      .toEqual(['plugins-title', 'core-title'])
    expect(wrapper.get('.page-header a').attributes('href')).toBe('/plugins/create')
    expect(wrapper.get('.page-header a').text()).toBe('✨ 创造模式')
    expect(button('开发者导入').exists()).toBe(true)
    const empty = wrapper.get('.card.empty-state')
    expect(empty.get('h3').text()).toBe('还未安装插件')
    expect(empty.get('a').attributes('href')).toBe('/plugins/create')
    expect(empty.get('a').text()).toBe('✨ 进入创造模式')
    expect(empty.findAll('button')).toHaveLength(1)
    await empty.get('button').trigger('click')
    await flushPromises()
    expect(pluginsApi.installExample).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.install-notice').text()).toContain('点击「审批」')
    expect(button('单词闪卡已安装').element.disabled).toBe(true)
    expect(wrapper.get('.plugin-card .badge-warning').text()).toBe('待审批')
    expect(wrapper.get('.plugin-card a').text()).toBe('预览')

    await button('审批').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="dialog"]').text()).toContain('isolated-sqlite')
    await button('批准并启用').trigger('click')
    await flushPromises()
    expect(pluginsApi.transition).toHaveBeenLastCalledWith('example', 'approve')
    expect(wrapper.get('.plugin-card a').text()).toBe('打开')
    expect(wrapper.get('.plugin-card a').attributes('href')).toBe('/plugins/example/view')

    await button('停用').trigger('click')
    await flushPromises()
    expect(wrapper.find('.plugin-card a').exists()).toBe(false)
    await button('启用').trigger('click')
    await flushPromises()
    expect(pluginsApi.transition).toHaveBeenLastCalledWith('example', 'enable')
    await button('日志').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="dialog"]').text()).toContain('INSTALL · SUCCESS')
    await button('关闭').trigger('click')

    await button('卸载').trigger('click')
    expect(pluginsApi.uninstall).not.toHaveBeenCalled()
    await button('确认卸载').trigger('click')
    await flushPromises()
    expect(pluginsApi.uninstall).toHaveBeenCalledWith('example')
    expect(wrapper.text()).toContain('还未安装插件')
  })

  it('counts and filters installed plugins, including an empty filter', async () => {
    vi.mocked(pluginsApi.list).mockResolvedValue([
      { ...example, status: 'ENABLED' },
      { ...example, id: 'embed', slug: 'external', name: '外部工具', pluginType: 'EXTERNAL_EMBED', status: 'FAILED' },
    ])
    await mountManager()

    expect(button('单词闪卡已安装').element.disabled).toBe(true)
    const filters = wrapper.get('[aria-label="按插件状态筛选"]')
    expect(filters.findAll('button').map((filter) => filter.text()))
      .toEqual(['全部 2', '已启用 1', '待审批 0', '已停用 0', '异常 1'])
    await button('异常 1').trigger('click')
    expect(button('异常 1').attributes('aria-pressed')).toBe('true')
    expect(wrapper.findAll('.plugin-card h3').map((card) => card.text())).toEqual(['外部工具'])
    await button('已停用 0').trigger('click')
    expect(wrapper.text()).toContain('当前筛选下没有插件')
    expect(wrapper.find('.card.empty-state').exists()).toBe(false)
    await button('全部 2').trigger('click')
    expect(wrapper.findAll('.plugin-card')).toHaveLength(2)
  })

  it('validates the external embed URL before installing', async () => {
    vi.mocked(pluginsApi.install).mockResolvedValue({ ...example, pluginType: 'EXTERNAL_EMBED' })
    await mountManager()
    await button('开发者导入').trigger('click')
    const dialog = wrapper.get('form')
    await dialog.get('select').setValue('embed')
    await dialog.get('input[placeholder="my-console"]').setValue('admin-console')
    await dialog.get('input[maxlength="120"]').setValue('控制台')
    await dialog.get('textarea').setValue('管理入口')
    await dialog.get('input[type="url"]').setValue('http://example.test/')
    await dialog.trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('HTTPS')
    expect(pluginsApi.install).not.toHaveBeenCalled()

    await dialog.get('input[type="url"]').setValue('https://example.test/')
    await dialog.trigger('submit')
    await flushPromises()
    expect(pluginsApi.install).toHaveBeenCalledWith({ manifest: {
      schemaVersion: '1.0', slug: 'admin-console', name: '控制台', description: '管理入口',
      version: '1.0.0', icon: '🧩', pluginType: 'EXTERNAL_EMBED',
      frontend: { mode: 'EXTERNAL_EMBED', externalUrl: 'https://example.test/' },
      permissions: { storage: 'none', network: 'embed-only' },
    } })
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)
  })

  it('installs a custom bundle from the selected files', async () => {
    vi.mocked(pluginsApi.install).mockResolvedValue(example)
    await mountManager()
    await button('开发者导入').trigger('click')
    const dialog = wrapper.get('form')
    const contents = [
      ['manifest.json', '{"pluginType":"FULLSTACK_SANDBOX"}'],
      ['handler.py', 'def handle(request, db): pass'],
      ['index.html', '<h1>闪卡</h1>'],
      ['schema.sql', 'CREATE TABLE cards (id INTEGER);'],
    ]
    const inputs = dialog.findAll('input[type="file"]')
    for (const [index, [name, content]] of contents.entries()) {
      const file = new File([content], name)
      Object.defineProperty(file, 'text', { value: async () => content })
      Object.defineProperty(inputs[index].element, 'files', { value: [file] })
      await inputs[index].trigger('change')
    }
    expect(dialog.get('[id="bundle-frontendHtml-file"]').text()).toMatch(/index\.html.* B/u)
    await dialog.trigger('submit')
    await flushPromises()
    expect(pluginsApi.install).toHaveBeenCalledWith({
      manifest: { pluginType: 'FULLSTACK_SANDBOX' },
      backendCode: contents[1][1], frontendHtml: contents[2][1], schemaSql: contents[3][1],
    })
  })

  it('shows validation diagnostics without offering approval or enable for a failed plugin', async () => {
    const failed: PluginDetail = {
      ...example, status: 'FAILED', verificationLog: { ok: false, errors: ['非法清单'], warnings: [] },
    }
    vi.mocked(pluginsApi.list).mockResolvedValue([failed])
    vi.mocked(pluginsApi.detail).mockResolvedValue(failed)
    await mountManager()
    expect(wrapper.text()).toContain('校验失败')
    expect(wrapper.findAll('.plugin-card a').length).toBe(0)
    expect(wrapper.findAll('button').map((item) => item.text())).not.toContain('审批')
    await button('日志').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="dialog"]').text()).toContain('非法清单')
  })
})
