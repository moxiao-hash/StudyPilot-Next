import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { pluginsApi, type UserPlugin } from '@/services/current/plugins'
import { usePluginsStore } from './plugins'

vi.mock('@/services/current/plugins', () => ({
  pluginsApi: { list: vi.fn(), installExample: vi.fn() },
}))

const installed: UserPlugin = {
  id: 'plugin-a', slug: 'cards', name: '闪卡', version: '1.0.0', description: '学习卡片',
  icon: '🃏', pluginType: 'FULLSTACK_SANDBOX', status: 'ENABLED',
  createdAt: '2026-12-13', updatedAt: '2026-12-13',
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

describe('plugins store', () => {
  it('handles list errors without rejecting and can retry', async () => {
    const store = usePluginsStore()
    vi.mocked(pluginsApi.list).mockRejectedValueOnce(new Error('offline'))
    await expect(store.loadPlugins()).resolves.toBeUndefined()
    expect(store.loading).toBe(false)
    expect(store.error).toBeTruthy()
    vi.mocked(pluginsApi.list).mockResolvedValueOnce([installed, {
      ...installed, id: 'disabled', status: 'DISABLED',
    }])
    await store.loadPlugins()
    expect(store.error).toBeNull()
    expect(store.enabledPlugins.map((item) => item.id)).toEqual(['plugin-a'])
  })

  it('discards a previous owner’s in-flight plugin list', async () => {
    const auth = useAuthStore()
    const store = usePluginsStore()
    auth.user = { id: 'owner-a', email: 'a@example.test', displayName: 'A', createdAt: '' }
    let resolveOld!: (plugins: UserPlugin[]) => void
    vi.mocked(pluginsApi.list).mockImplementationOnce(
      () => new Promise((resolve) => { resolveOld = resolve }),
    )
    const old = store.loadPlugins()
    await Promise.resolve()
    auth.user = { ...auth.user, id: 'owner-b' }
    vi.mocked(pluginsApi.list).mockResolvedValueOnce([])
    await store.loadPlugins()
    resolveOld([installed])
    await old
    expect(store.plugins).toEqual([])
    expect(store.loading).toBe(false)
  })
})
