import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { pluginsApi, type UserPlugin } from '@/services/current/plugins'
import { describeError } from '@/services/http'
import { useAuthStore } from './auth'

export const usePluginsStore = defineStore('plugins', () => {
  const auth = useAuthStore()
  const plugins = ref<UserPlugin[]>([])
  const loading = ref(false)
  const error = ref<string | null>(null)
  const enabledPlugins = computed(() => plugins.value.filter((plugin) => plugin.status === 'ENABLED'))
  let ownerRevision = 0
  let listRevision = 0
  let pending: Promise<void> | null = null

  watch(() => auth.user?.id, () => {
    ownerRevision++
    listRevision++
    pending = null
    plugins.value = []
    loading.value = false
    error.value = null
  }, { flush: 'sync' })

  function loadPlugins({ refresh = false } = {}): Promise<void> {
    if (pending && !refresh) return pending
    const revision = ++listRevision
    loading.value = true
    error.value = null
    pending = Promise.resolve().then(async () => {
      if (revision !== listRevision) return
      try {
        const items = await pluginsApi.list()
        if (revision === listRevision) plugins.value = items
      } catch (cause) {
        if (revision === listRevision) error.value = describeError(cause)
      } finally {
        if (revision === listRevision) {
          loading.value = false
          pending = null
        }
      }
    })
    return pending
  }

  async function savePlugin(operation: () => Promise<UserPlugin>) {
    const owner = ownerRevision
    const plugin = await operation()
    if (owner !== ownerRevision) return
    const index = plugins.value.findIndex(({ id }) => id === plugin.id)
    if (index < 0) plugins.value.push(plugin)
    else plugins.value[index] = plugin
    refreshPendingList()
  }

  async function uninstall(id: string) {
    const owner = ownerRevision
    await pluginsApi.uninstall(id)
    if (owner !== ownerRevision) return
    plugins.value = plugins.value.filter((plugin) => plugin.id !== id)
    refreshPendingList()
  }

  function refreshPendingList() {
    if (!pending) return
    void loadPlugins({ refresh: true })
  }

  return { plugins, enabledPlugins, loading, error, loadPlugins, savePlugin, uninstall }
})
