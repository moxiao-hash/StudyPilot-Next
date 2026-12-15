import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import AppShell from './AppShell.vue'
import { useAuthStore } from '@/stores/auth'
import { useLearningSpacesStore } from '@/stores/learningSpaces'
import { learningSpacesApi, type LearningSpace } from '@/services/current/learningSpaces'

import { pluginsApi, type UserPlugin } from '@/services/current/plugins'
import { usePluginsStore } from '@/stores/plugins'

vi.mock('@/services/current/plugins', () => ({
  pluginsApi: { list: vi.fn() },
}))

vi.mock('@/services/current/learningSpaces', () => ({
  learningSpacesApi: {
    listSpaces: vi.fn(),
    getCurrentSpace: vi.fn(),
    createSpace: vi.fn(),
    activateSpace: vi.fn(),
    updateSpace: vi.fn(),
    archiveSpace: vi.fn(),
  },
}))

const javaSpace: LearningSpace = {
  id: 'space-java',
  name: 'Java + AI 全栈路线',
  subject: 'Java + AI',
  description: '默认内置的 Java + AI 全栈学习空间',
  scopeKeywords: 'Java, Spring Boot',
  spaceType: 'BUILTIN_TEMPLATE',
  templateId: 'tpl-java',
  userRoadmapId: 'roadmap-java',
  active: true,
  archived: false,
  createdAt: '2026-12-10T00:00:00Z',
  updatedAt: '2026-12-10T00:00:00Z',
}

const rustSpace: LearningSpace = {
  ...javaSpace,
  id: 'space-rust',
  name: 'Rust 系统编程',
  subject: 'Rust',
  description: null,
  scopeKeywords: null,
  spaceType: 'CUSTOM',
  templateId: null,
  userRoadmapId: null,
  active: false,
}

async function mountShell() {
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.restored = true
  auth.user = {
    id: 'user-1',
    email: 'user@example.com',
    displayName: '测试学员',
    createdAt: '2026-12-10T00:00:00Z',
  }
  auth.accessToken = 'test-token'

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/plugins', name: 'plugins', component: { template: '<div />' } },
      { path: '/plugins/create', name: 'plugin-creator', component: { template: '<div />' } },
      { path: '/plugins/:pluginId/view', name: 'plugin-view', component: { template: '<div />' } },
    ],
  })
  await router.push('/')
  await router.isReady()

  const wrapper = mount(AppShell, {
    global: { plugins: [pinia, router] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

describe('AppShell learning-space switcher', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    document.body.innerHTML = ''
    vi.mocked(pluginsApi.list).mockResolvedValue([])
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValue([javaSpace, rustSpace])
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('shows current space name/subject and lists spaces in the select', async () => {
    const wrapper = await mountShell()

    const current = wrapper.find('[data-testid="learning-space-current"]')
    expect(current.exists()).toBe(true)
    expect(current.text()).toContain('Java + AI 全栈路线')
    expect(current.text()).toContain('Java + AI')

    const select = wrapper.find('[data-testid="learning-space-select"]')
    expect(select.exists()).toBe(true)
    const options = select.findAll('option')
    expect(options).toHaveLength(2)
    expect(options[0].attributes('value')).toBe('space-java')
    expect(options[1].attributes('value')).toBe('space-rust')
    expect((select.element as HTMLSelectElement).value).toBe('space-java')
    wrapper.unmount()
  })

  it('switching space calls activate and refreshes the current view', async () => {
    vi.mocked(learningSpacesApi.activateSpace).mockResolvedValue({ ...rustSpace, active: true })
    const events: Event[] = []
    const handler = (e: Event) => events.push(e)
    window.addEventListener('studypilot:business-data-changed', handler)

    const wrapper = await mountShell()
    const store = useLearningSpacesStore()
    expect(store.activeSpace?.id).toBe('space-java')

    await wrapper.find('[data-testid="learning-space-select"]').setValue('space-rust')
    await flushPromises()
    window.removeEventListener('studypilot:business-data-changed', handler)

    expect(learningSpacesApi.activateSpace).toHaveBeenCalledWith('space-rust')
    expect(store.activeSpace?.id).toBe('space-rust')
    expect(events.length).toBeGreaterThanOrEqual(1)
    wrapper.unmount()
  })

  it('creates a space from the dialog and closes it on success', async () => {
    const created: LearningSpace = {
      ...rustSpace,
      id: 'space-go',
      name: 'Go 并发编程',
      subject: 'Go',
      active: true,
    }
    vi.mocked(learningSpacesApi.createSpace).mockResolvedValue(created)

    const wrapper = await mountShell()
    await wrapper.find('[data-testid="learning-space-create-button"]').trigger('click')
    expect(wrapper.find('[data-testid="learning-space-create-dialog"]').exists()).toBe(true)

    await wrapper.find('[data-testid="learning-space-name-input"]').setValue('Go 并发编程')
    await wrapper.find('[data-testid="learning-space-subject-input"]').setValue('Go')
    await wrapper
      .find('[data-testid="learning-space-keywords-input"]')
      .setValue('Go, Goroutine')
    await wrapper
      .find('[data-testid="learning-space-description-input"]')
      .setValue('并发与 channel')

    await wrapper.find('[data-testid="learning-space-create-submit"]').trigger('click')
    await flushPromises()

    expect(learningSpacesApi.createSpace).toHaveBeenCalledWith({
      name: 'Go 并发编程',
      subject: 'Go',
      activate: true,
      scopeKeywords: 'Go, Goroutine',
      description: '并发与 channel',
    })
    expect(wrapper.find('[data-testid="learning-space-create-dialog"]').exists()).toBe(false)
    expect(useLearningSpacesStore().activeSpace?.id).toBe('space-go')
    wrapper.unmount()
  })

  it('rejects empty name/subject without calling the API', async () => {
    const wrapper = await mountShell()
    await wrapper.find('[data-testid="learning-space-create-button"]').trigger('click')

    await wrapper.find('[data-testid="learning-space-create-submit"]').trigger('click')
    await flushPromises()

    expect(learningSpacesApi.createSpace).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="learning-space-create-dialog"]').text()).toContain(
      '请填写学习空间名称与学科',
    )
    wrapper.unmount()
  })
  it('links the plugin center and shows only enabled plugins in the sidebar', async () => {
    const plugin: UserPlugin = {
      id: 'cards', slug: 'vocab-flashcards', name: '艾宾浩斯单词闪卡', description: '闪卡',
      version: '1.0.0', icon: '🃏', pluginType: 'FULLSTACK_SANDBOX', status: 'ENABLED',
      createdAt: '', updatedAt: '',
    }
    vi.mocked(pluginsApi.list).mockResolvedValue([
      plugin, { ...plugin, id: 'unapproved', name: '未审批插件', status: 'PENDING_APPROVAL' },
    ])
    const wrapper = await mountShell()
    const sidebar = wrapper.get('nav')
    expect(sidebar.text()).toContain('扩展')
    expect(sidebar.get('[aria-label="插件中心"]').attributes('href')).toBe('/plugins')
    expect(sidebar.get('[aria-label="创造模式"]').attributes('href')).toBe('/plugins/create')
    expect(sidebar.text()).toContain('我的插件')
    expect(sidebar.get('[aria-label="艾宾浩斯单词闪卡"]').attributes('href')).toBe('/plugins/cards/view')
    expect(sidebar.text()).not.toContain('未审批插件')
    await usePluginsStore().savePlugin(async () => ({ ...plugin, status: 'DISABLED' }))
    await flushPromises()
    expect(sidebar.text()).not.toContain('我的插件')
    wrapper.unmount()
  })

})
