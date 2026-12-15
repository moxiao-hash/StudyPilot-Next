import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { pluginsApi, type PluginDetail } from '@/services/current/plugins'
import { usePluginsStore } from '@/stores/plugins'
import PluginApprovalCard from './PluginApprovalCard.vue'

const plugin: PluginDetail = {
  id: 'plug-1',
  slug: 'pomodoro-timer',
  name: '番茄钟',
  version: '1.0.0',
  description: '记录专注',
  icon: '⏱',
  pluginType: 'FULLSTACK_SANDBOX',
  status: 'PENDING_APPROVAL',
  createdAt: '2026-12-15T00:00:00Z',
  updatedAt: '2026-12-15T00:00:00Z',
  manifest: {
    permissions: { storage: 'plugin-local', network: 'none' },
    agentTools: [{
      name: 'get_stats',
      description: '查看统计',
      route: { method: 'GET', path: '/stats' },
    }],
  },
  verificationLog: {
    ok: true, errors: [], warnings: [],
    diagnostics: [{ code: 'W1', file: 'frontend/index.html', line: 3, message: '检查标题', hint: '添加说明' }],
  },
  auditLogs: [],
}

describe('PluginApprovalCard', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  async function mountCard() {
    const pinia = createPinia()
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/plugins/:pluginId/view', name: 'plugin-view', component: { template: '<div />' } }],
    })
    await router.push('/plugins/plug-1/view')
    vi.spyOn(pluginsApi, 'detail').mockResolvedValue(plugin)
    const wrapper = mount(PluginApprovalCard, { props: { plugin }, global: { plugins: [pinia, router] } })
    await flushPromises()
    return { wrapper, store: usePluginsStore(pinia) }
  }

  it('shows the installed permissions, declared tools, diagnostics and isolated preview', async () => {
    const preview = vi.spyOn(pluginsApi, 'frontend').mockResolvedValue({
      mode: 'IFRAME_BUNDLE', html: '<h1>番茄钟</h1><script>throw Error()</script>',
    })
    const { wrapper } = await mountCard()

    expect(wrapper.text()).toContain('plugin-local')
    expect(wrapper.text()).toContain('get_stats')
    expect(wrapper.text()).toContain('frontend/index.html:3')
    expect(wrapper.text()).toContain('添加说明')
    expect(preview).not.toHaveBeenCalled()
    await wrapper.get('[data-testid="plugin-approval-preview"]').trigger('click')
    await flushPromises()
    const iframe = wrapper.get('iframe')
    expect(iframe.attributes('sandbox')).toBe('')
    expect(iframe.attributes('srcdoc')).toContain("default-src 'none'")
    expect(iframe.attributes('srcdoc')).toContain('<h1>番茄钟</h1>')
    wrapper.unmount()
  })

  it('approves with one request and opens the normal plugin route', async () => {
    const enabled = { ...plugin, status: 'ENABLED' as const }
    const approve = vi.spyOn(pluginsApi, 'transition').mockResolvedValue(enabled)
    const { wrapper, store } = await mountCard()

    await wrapper.get('[data-testid="plugin-approval-approve"]').trigger('click')
    await flushPromises()
    expect(approve).toHaveBeenCalledExactlyOnceWith('plug-1', 'approve')
    expect(store.enabledPlugins).toEqual([enabled])
    await wrapper.setProps({ plugin: enabled })
    expect(wrapper.get('a').text()).toBe('立即打开')
    expect(wrapper.get('a').attributes('href')).toBe('/plugins/plug-1/view')
    wrapper.unmount()
  })

  it('keeps the approval action available after a failed approval', async () => {
    vi.spyOn(pluginsApi, 'transition').mockRejectedValue(new Error('审批失败'))
    const { wrapper, store } = await mountCard()
    await wrapper.get('[data-testid="plugin-approval-approve"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toBeTruthy()
    expect(wrapper.get<HTMLButtonElement>('[data-testid="plugin-approval-approve"]').element.disabled).toBe(false)
    expect(store.enabledPlugins).toEqual([])
    wrapper.unmount()
  })
})
