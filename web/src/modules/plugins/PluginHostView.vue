<template>
  <section class="plugin-host">
    <header class="plugin-host-header">
      <div class="host-identity">
        <RouterLink class="btn btn-secondary btn-sm" :to="{ name: 'plugins' }">← 返回插件中心</RouterLink>
        <div class="host-title">
          <h1>{{ plugin?.name ?? '插件页面' }}</h1>
          <span v-if="plugin" class="badge" :class="statusInfo[plugin.status].badge">
            {{ statusInfo[plugin.status].label }}
          </span>
        </div>
      </div>
      <a v-if="externalUrl" class="btn btn-secondary btn-sm" :href="externalUrl"
        target="_blank" rel="noopener noreferrer">在新标签页打开 ↗</a>
    </header>
    <p v-if="loading" role="status">正在加载插件…</p>
    <p v-else-if="error" role="alert">{{ error }}</p>
    <iframe
      v-else-if="sandboxHtml"
      :key="channel"
      ref="iframeRef"
      title="插件页面"
      sandbox="allow-scripts"
      referrerpolicy="no-referrer"
      :srcdoc="sandboxHtml"
    />
    <iframe
      v-else-if="externalUrl"
      :key="externalUrl"
      title="外部嵌入插件"
      sandbox="allow-scripts allow-forms"
      referrerpolicy="no-referrer"
      :src="externalUrl"
    />
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { isHttpsEmbed, pluginsApi, type PluginMethod, type PluginStatus } from '@/services/current/plugins'
import { describeError } from '@/services/http'
import { useAuthStore } from '@/stores/auth'
import { usePluginsStore } from '@/stores/plugins'

const route = useRoute()
const auth = useAuthStore()
const store = usePluginsStore()
const plugin = computed(() => store.plugins.find(({ id }) => id === route.params.pluginId))
const statusInfo: Record<PluginStatus, { label: string; badge: string }> = {
  ENABLED: { label: '已启用', badge: 'badge-success' },
  PENDING_APPROVAL: { label: '待审批', badge: 'badge-warning' },
  DISABLED: { label: '已停用', badge: 'badge-neutral' },
  FAILED: { label: '校验失败', badge: 'badge-danger' },
}
const iframeRef = ref<HTMLIFrameElement | null>(null)
const sandboxHtml = ref('')
const externalUrl = ref('')
const loading = ref(false)
const error = ref('')
const channel = ref('')
const methods = new Set(['GET', 'POST', 'PUT', 'PATCH', 'DELETE'])
const activeCalls = new Set<string>()
const CSP = [
  "default-src 'none'",
  "script-src 'unsafe-inline'",
  "style-src 'unsafe-inline'",
  'img-src data:',
  "base-uri 'none'",
  "form-action 'none'",
].join('; ')

function sandboxDocument(html: string, token: string) {
  const script = `
    (() => {
      const token = ${JSON.stringify(token)};
      const hostOrigin = ${JSON.stringify(window.location.origin)};
      let pending = 0;
      let sequence = 0;

      window.StudyPilotPlugin = Object.freeze({
        invoke(method, path, payload) {
          return new Promise((resolve, reject) => {
            if (pending >= 16) {
              reject(new Error('插件调用过于频繁'));
              return;
            }
            const id = String(++sequence);
            const { port1, port2 } = new MessageChannel();
            pending++;
            const finish = () => {
              pending--;
              clearTimeout(timer);
              port1.close();
            };
            const timer = setTimeout(() => {
              finish();
              reject(new Error('插件调用超时'));
            }, 50000);
            port1.onmessage = ({ data }) => {
              finish();
              if (data.error) reject(new Error(data.error));
              else resolve(data.result);
            };
            try {
              parent.postMessage({
                type: 'studypilot:plugin:invoke', channel: token, id, method, path, payload,
              }, hostOrigin, [port2]);
            } catch (error) {
              finish();
              port2.close();
              reject(error);
            }
          });
        },
      });
    })();
  `
  return `<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${CSP}"><script>${script}<${'/script'}>${html}`
}

watch(() => [route.params.pluginId, auth.user?.id] as const, async ([id, owner], _old, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  sandboxHtml.value = ''
  externalUrl.value = ''
  channel.value = ''
  activeCalls.clear()
  error.value = ''
  loading.value = false
  if (auth.restored && !owner) return
  loading.value = typeof id === 'string' && Boolean(id)
  if (!loading.value || typeof id !== 'string') {
    error.value = '插件不存在'
    return
  }
  if (!plugin.value) void store.loadPlugins()
  try {
    const frontend = await pluginsApi.frontend(id)
    if (!current) return
    if (frontend.mode === 'IFRAME_BUNDLE' && typeof frontend.html === 'string' && frontend.html.trim()) {
      const bytes = crypto.getRandomValues(new Uint8Array(16))
      channel.value = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
      sandboxHtml.value = sandboxDocument(frontend.html, channel.value)
    } else if (frontend.mode === 'EXTERNAL_EMBED' && isHttpsEmbed(frontend.externalUrl)) {
      externalUrl.value = frontend.externalUrl
    } else {
      error.value = '插件未提供有效的前端入口'
    }
  } catch (cause) {
    if (current) error.value = describeError(cause)
  } finally {
    if (current) loading.value = false
  }
}, { immediate: true, flush: 'sync' })

async function onMessage(event: MessageEvent) {
  if (event.source !== iframeRef.value?.contentWindow || event.origin !== 'null' || !channel.value) return
  const frame = iframeRef.value
  const port = event.ports[0]
  const pluginId = route.params.pluginId
  const data = event.data
  if (!frame || !port || typeof pluginId !== 'string' || !data || data.type !== 'studypilot:plugin:invoke'
      || data.channel !== channel.value || typeof data.id !== 'string' || !/^\d{1,16}$/.test(data.id)) return

  const { id, method, path, payload, channel: token } = data
  const reply = (fields: Record<string, unknown>) => {
    if (iframeRef.value === frame && channel.value === token) {
      port.postMessage(fields)
    }
    port.close()
  }
  if (activeCalls.has(id)) {
    port.close()
    return
  }
  if (activeCalls.size >= 16) {
    reply({ error: '插件调用过于频繁' })
    return
  }
  if (typeof method !== 'string' || !methods.has(method) || typeof path !== 'string'
      || !/^\/(?:[\w.~-]+(?:\/[\w.~-]+)*)?$/.test(path)
      || path.split('/').some((segment) => segment === '.' || segment === '..')) {
    reply({ error: '插件请求的方法或路径无效' })
    return
  }
  if (method === 'GET' && payload != null
      && (typeof payload !== 'object' || Array.isArray(payload))) {
    reply({ error: 'GET 请求的查询参数必须是对象' })
    return
  }

  activeCalls.add(id)
  try {
    const serialized = JSON.stringify(payload ?? null)
    if (new TextEncoder().encode(serialized).byteLength > 512 * 1024) {
      reply({ error: '插件请求体超过 512 KiB' })
      return
    }
    const result = await pluginsApi.invoke(pluginId, {
      method: method as PluginMethod,
      path,
      ...(method === 'GET' ? { query: payload ?? {} } : { body: payload ?? null }),
    })
    reply({ result })
  } catch (cause) {
    reply({ error: describeError(cause) })
  } finally {
    if (channel.value === token) activeCalls.delete(id)
  }
}

onMounted(() => window.addEventListener('message', onMessage))
onUnmounted(() => window.removeEventListener('message', onMessage))
</script>

<style scoped>
.plugin-host {
  display: grid;
  gap: 12px;
  padding: 20px 24px;
}

.plugin-host-header, .host-identity, .host-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.plugin-host-header {
  justify-content: space-between;
  padding: 12px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius);
  background: var(--color-surface);
}

.host-title h1 {
  font-size: 18px;
  overflow-wrap: anywhere;
}

.plugin-host > p {
  margin: 0;
}

.plugin-host > [role="alert"] {
  color: var(--color-danger);
}

@media (max-width: 640px) {
  .plugin-host { padding: 12px; }
}

.plugin-host iframe {
  width: 100%;
  min-height: min(760px, 76vh);
  border: 1px solid var(--color-border, #d9e2ee);
  border-radius: 12px;
  background: white;
}
</style>
