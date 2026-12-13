<template>
  <div class="plugin-center">
    <section aria-labelledby="core-title">
      <div class="section-heading">
        <h1 id="core-title">主干能力</h1>
        <span class="tag">只读</span>
      </div>
      <p v-if="coreLoading" role="status">正在加载主干能力…</p>
      <p v-else-if="coreError" class="error" role="alert">{{ coreError }}</p>
      <p v-else-if="!coreCapabilities.length">暂无主干能力</p>
      <ul v-else class="core-grid">
        <li v-for="capability in coreCapabilities" :key="capability.id" class="panel">
          <strong>{{ capability.name }}</strong>
          <p>{{ capability.description }}</p>
        </li>
      </ul>
    </section>

    <section aria-labelledby="plugins-title">
      <div class="section-heading">
        <h2 id="plugins-title">我的插件</h2>
        <div class="actions">
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="installExample">
            安装单词闪卡
          </button>
          <button class="btn btn-primary" type="button" :disabled="busy" @click="openInstall">
            安装插件
          </button>
        </div>
      </div>
      <p v-if="actionError" class="error" role="alert">{{ actionError }}</p>
      <p v-if="store.loading && !store.plugins.length" role="status">正在加载插件…</p>
      <p v-else-if="store.error" class="error" role="alert">
        {{ store.error }}
        <button class="btn btn-ghost btn-sm" type="button" @click="store.loadPlugins()">重试</button>
      </p>
      <p v-else-if="!store.plugins.length" class="empty">还没有安装插件。</p>
      <ul v-if="store.plugins.length" class="plugin-list">
        <li v-for="plugin in store.plugins" :key="plugin.id" class="panel plugin-row">
          <div class="plugin-info">
            <span class="plugin-icon" aria-hidden="true">{{ plugin.icon || '🧩' }}</span>
            <div>
              <strong>{{ plugin.name }}</strong>
              <small>v{{ plugin.version }} · {{ plugin.pluginType === 'EXTERNAL_EMBED' ? '外部嵌入' : '全栈插件' }}</small>
              <p>{{ plugin.description }}</p>
              <span class="tag" :data-status="plugin.status">{{ statusLabels[plugin.status] }}</span>
            </div>
          </div>
          <div class="actions">
            <RouterLink
              v-if="plugin.status === 'ENABLED' || plugin.status === 'PENDING_APPROVAL'"
              class="btn btn-secondary btn-sm"
              :to="{ name: 'plugin-view', params: { pluginId: plugin.id } }"
            >{{ plugin.status === 'ENABLED' ? '打开' : '预览' }}</RouterLink>
            <button v-if="plugin.status === 'PENDING_APPROVAL'" class="btn btn-primary btn-sm" type="button"
              :disabled="busy" @click="showDetails(plugin.id, true)">审批</button>
            <button v-if="plugin.status === 'DISABLED'" class="btn btn-secondary btn-sm" type="button"
              :disabled="busy" @click="transition(plugin.id, 'enable')">启用</button>
            <button v-if="plugin.status === 'ENABLED'" class="btn btn-secondary btn-sm" type="button"
              :disabled="busy" @click="transition(plugin.id, 'disable')">停用</button>
            <button class="btn btn-ghost btn-sm" type="button" :disabled="busy"
              @click="showDetails(plugin.id)">日志</button>
            <button class="btn btn-ghost btn-sm danger" type="button" :disabled="busy"
              @click="openUninstall(plugin)">卸载</button>
          </div>
        </li>
      </ul>
    </section>

    <div v-if="installOpen" class="overlay" @click.self="closeInstall" @keydown.esc="closeInstall">
      <form class="dialog" role="dialog" aria-modal="true" aria-labelledby="install-title" @submit.prevent="submitInstall">
        <h2 id="install-title">安装插件</h2>
        <label>安装方式
          <select v-model="mode" class="input">
            <option value="bundle">自定义 Bundle</option>
            <option value="embed">外部嵌入</option>
          </select>
        </label>
        <template v-if="mode === 'bundle'">
          <label>manifest.json <input type="file" accept=".json,application/json" required
            @change="selectFile('manifest', $event)"></label>
          <label>backend/handler.py <input type="file" accept=".py" required
            @change="selectFile('backendCode', $event)"></label>
          <label>前端 HTML <input type="file" accept=".html,text/html" required
            @change="selectFile('frontendHtml', $event)"></label>
          <label>schema.sql（可选） <input type="file" accept=".sql"
            @change="selectFile('schemaSql', $event)"></label>
        </template>
        <template v-else>
          <label>标识 <input v-model.trim="embed.slug" class="input" required
            pattern="[a-z0-9][a-z0-9\-]{1,47}" placeholder="my-console"></label>
          <label>显示名称 <input v-model.trim="embed.name" class="input" maxlength="120" required></label>
          <label>简介 <textarea v-model.trim="embed.description" class="input" maxlength="500" required /></label>
          <label>HTTPS 网址 <input v-model.trim="embed.url" class="input" type="url" required
            placeholder="https://example.com/dashboard"></label>
        </template>
        <p v-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
        <div class="actions dialog-actions">
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="closeInstall">取消</button>
          <button class="btn btn-primary" type="submit" :disabled="busy">{{ busy ? '安装中…' : '安装并校验' }}</button>
        </div>
      </form>
    </div>

    <div v-if="detail" class="overlay" @click.self="closeDetail" @keydown.esc="closeDetail">
      <section class="dialog" role="dialog" aria-modal="true" aria-labelledby="detail-title">
        <h2 id="detail-title">{{ detail.name }} · {{ approving ? '审批' : '插件日志' }}</h2>
        <dl v-if="detail.manifest?.permissions" class="permission-list">
          <dt>存储权限</dt><dd>{{ detail.manifest.permissions.storage }}</dd>
          <dt>网络权限</dt><dd>{{ detail.manifest.permissions.network }}</dd>
        </dl>
        <p v-if="detail.externalUrl">嵌入网址 · {{ detail.externalUrl }}</p>
        <p v-if="detail.lastError" class="error">{{ detail.lastError }}</p>
        <ul v-if="detail.verificationLog?.errors.length || detail.verificationLog?.warnings.length">
          <li v-for="(line, index) in [...detail.verificationLog.errors, ...detail.verificationLog.warnings]"
            :key="index">{{ line }}</li>
        </ul>
        <template v-if="!approving">
          <p v-if="!detail.auditLogs.length">暂无审计日志</p>
          <ul v-else class="audit-list">
            <li v-for="log in detail.auditLogs" :key="log.id">
              <span>{{ log.action }} · {{ log.status }}</span>
              <time :datetime="log.createdAt">{{ formatDate(log.createdAt) }}</time>
              <pre v-if="log.detail != null">{{ formatLog(log.detail) }}</pre>
            </li>
          </ul>
        </template>
        <p v-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
        <div class="actions dialog-actions">
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="closeDetail">关闭</button>
          <button v-if="approving && detail.status === 'PENDING_APPROVAL'" class="btn btn-primary"
            type="button" :disabled="busy" @click="transition(detail.id, 'approve')">批准并启用</button>
        </div>
      </section>
    </div>

    <div v-if="removing" class="overlay" @click.self="closeUninstall" @keydown.esc="closeUninstall">
      <section class="dialog" role="alertdialog" aria-modal="true" aria-labelledby="uninstall-title">
        <h2 id="uninstall-title">卸载 {{ removing.name }}？</h2>
        <p>这会永久删除该插件及其独立存储的数据。</p>
        <p v-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
        <div class="actions dialog-actions">
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="closeUninstall">取消</button>
          <button class="btn btn-primary" type="button" :disabled="busy" @click="uninstall">确认卸载</button>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import {
  isHttpsEmbed, pluginsApi, type CoreCapability, type PluginDetail, type PluginInstallRequest,
  type PluginStatus, type UserPlugin,
} from '@/services/current/plugins'
import { describeError } from '@/services/http'
import { useAuthStore } from '@/stores/auth'
import { usePluginsStore } from '@/stores/plugins'

const auth = useAuthStore()
const store = usePluginsStore()
const coreCapabilities = ref<CoreCapability[]>([])
const coreLoading = ref(false)
const coreError = ref('')
const actionError = ref('')
const dialogError = ref('')
const busy = ref(false)
const installOpen = ref(false)
const mode = ref<'bundle' | 'embed'>('bundle')
const detail = ref<PluginDetail | null>(null)
const approving = ref(false)
const removing = ref<UserPlugin | null>(null)
const embed = reactive({ slug: '', name: '', description: '', url: '' })
const files = new Map<'manifest' | 'backendCode' | 'frontendHtml' | 'schemaSql', File>()
let ownerRevision = 0

const statusLabels: Record<PluginStatus, string> = {
  PENDING_APPROVAL: '待审批',
  ENABLED: '已启用',
  DISABLED: '已停用',
  FAILED: '校验失败',
}

watch(() => auth.user?.id, async (owner, _old, onCleanup) => {
  ownerRevision++
  let current = true
  onCleanup(() => { current = false })
  busy.value = false
  installOpen.value = false
  detail.value = null
  removing.value = null
  actionError.value = ''
  dialogError.value = ''
  coreCapabilities.value = []
  coreError.value = ''
  coreLoading.value = false
  if (auth.restored && !owner) return
  coreLoading.value = true
  void store.loadPlugins()
  try {
    const capabilities = await pluginsApi.coreCapabilities()
    if (current) coreCapabilities.value = capabilities
  } catch (cause) {
    if (current) coreError.value = describeError(cause)
  } finally {
    if (current) coreLoading.value = false
  }
}, { immediate: true })

watch(mode, () => files.clear())

async function perform(operation: (isCurrent: () => boolean) => Promise<void>, inDialog = false) {
  if (busy.value) return
  const revision = ownerRevision
  const isCurrent = () => revision === ownerRevision
  const target = inDialog ? dialogError : actionError
  busy.value = true
  target.value = ''
  try {
    await operation(isCurrent)
  } catch (cause) {
    if (isCurrent()) target.value = describeError(cause)
  } finally {
    if (isCurrent()) busy.value = false
  }
}

function installExample() {
  return perform(() => store.savePlugin(pluginsApi.installExample))
}

function openInstall() {
  Object.assign(embed, { slug: '', name: '', description: '', url: '' })
  files.clear()
  mode.value = 'bundle'
  dialogError.value = ''
  installOpen.value = true
}

function closeInstall() {
  if (!busy.value) installOpen.value = false
}

function selectFile(field: Parameters<typeof files.get>[0], event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (file) files.set(field, file)
  else files.delete(field)
}

async function buildInstall(): Promise<PluginInstallRequest | null> {
  if (mode.value === 'embed') {
    if (!isHttpsEmbed(embed.url)) {
      dialogError.value = '请输入有效的 HTTPS 网址'
      return null
    }
    return { manifest: {
      schemaVersion: '1.0', slug: embed.slug, name: embed.name, description: embed.description,
      version: '1.0.0', icon: '🧩', pluginType: 'EXTERNAL_EMBED',
      frontend: { mode: 'EXTERNAL_EMBED', externalUrl: embed.url },
      permissions: { storage: 'none', network: 'embed-only' },
    } }
  }

  const manifestFile = files.get('manifest')
  const backend = files.get('backendCode')
  const frontend = files.get('frontendHtml')
  const schema = files.get('schemaSql')
  if (!manifestFile || !backend || !frontend) {
    dialogError.value = '请选择清单、Python 处理器与前端 HTML'
    return null
  }
  if (frontend.size > 256 * 1024 || [manifestFile, backend, schema].some((file) => (file?.size ?? 0) > 512 * 1024)) {
    dialogError.value = '前端 HTML 最大 256 KiB，其他文件各最大 512 KiB'
    return null
  }
  const totalSize = [manifestFile, backend, frontend, schema]
    .reduce((total, file) => total + (file?.size ?? 0), 0)
  if (totalSize > 1024 * 1024) {
    dialogError.value = '插件包最大 1 MiB'
    return null
  }
  const manifestText = await manifestFile.text()
  let manifest: unknown
  try {
    manifest = JSON.parse(manifestText)
  } catch {
    dialogError.value = 'manifest.json 格式无效'
    return null
  }
  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)
      || !('pluginType' in manifest) || manifest.pluginType !== 'FULLSTACK_SANDBOX') {
    dialogError.value = '清单须声明 FULLSTACK_SANDBOX'
    return null
  }
  const [backendCode, frontendHtml, schemaSql] = await Promise.all([
    backend.text(), frontend.text(), schema?.text(),
  ])
  return { manifest: manifest as Record<string, unknown>, backendCode, frontendHtml, schemaSql }
}

function submitInstall() {
  return perform(async (isCurrent) => {
    const input = await buildInstall()
    if (!input || !isCurrent()) return
    await store.savePlugin(() => pluginsApi.install(input))
    if (isCurrent()) installOpen.value = false
  }, true)
}

function showDetails(id: string, forApproval = false) {
  return perform(async (isCurrent) => {
    const result = await pluginsApi.detail(id)
    if (!isCurrent()) return
    approving.value = forApproval
    dialogError.value = ''
    detail.value = result
  })
}

function closeDetail() {
  if (!busy.value) detail.value = null
}

function transition(id: string, action: 'approve' | 'enable' | 'disable') {
  return perform(async (isCurrent) => {
    await store.savePlugin(() => pluginsApi.transition(id, action))
    if (isCurrent() && action === 'approve') detail.value = null
  }, action === 'approve')
}

function openUninstall(plugin: UserPlugin) {
  dialogError.value = ''
  removing.value = plugin
}

function closeUninstall() {
  if (!busy.value) {
    removing.value = null
    dialogError.value = ''
  }
}

function uninstall() {
  const plugin = removing.value
  if (!plugin) return
  return perform(async (isCurrent) => {
    await store.uninstall(plugin.id)
    if (isCurrent()) removing.value = null
  }, true)
}

function formatDate(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

function formatLog(detail: unknown) {
  return typeof detail === 'string' ? detail : JSON.stringify(detail, null, 2)
}
</script>

<style scoped>
.plugin-center { display: grid; gap: 32px; max-width: 1120px; }
.section-heading, .actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.section-heading { justify-content: space-between; margin-bottom: 12px; }
.section-heading h1, .section-heading h2, .dialog h2 { margin: 0; }
.core-grid, .plugin-list, .audit-list { display: grid; gap: 10px; list-style: none; padding: 0; margin: 0; }
.core-grid { grid-template-columns: repeat(auto-fit, minmax(min(210px, 100%), 1fr)); }
.panel, .empty { background: var(--color-surface, white); border: 1px solid var(--color-border, #d9e2ee); border-radius: 12px; padding: 16px; }
.panel p { margin: 4px 0 0; overflow-wrap: anywhere; }
.plugin-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; }
.plugin-info { display: flex; gap: 12px; align-items: flex-start; min-width: 0; }
.plugin-info small { display: block; opacity: .75; margin-top: 2px; }
.plugin-icon { font-size: 24px; }
.tag { display: inline-block; padding: 2px 8px; margin-top: 6px; border-radius: 999px; background: #edf1f6; color: #344358; font-size: 12px; }
.tag[data-status="ENABLED"] { background: #e1f4e7; color: #196941; }
.tag[data-status="PENDING_APPROVAL"] { background: #fff2d6; color: #774b0d; }
.tag[data-status="FAILED"] { background: #fae6e4; color: #a32a23; }
.error, .danger { color: #a32a23; }
.overlay { position: fixed; z-index: 30; inset: 0; display: grid; place-items: center; background: #17253977; padding: 16px; }
.dialog { display: grid; gap: 14px; width: min(540px, 100%); max-height: 90vh; overflow: auto; padding: 20px; border-radius: 12px; background: var(--color-surface, white); overflow-wrap: anywhere; }
.dialog label { display: grid; gap: 5px; }
.dialog-actions { justify-content: flex-end; }
.permission-list { display: grid; grid-template-columns: auto 1fr; gap: 4px 12px; margin: 0; }
.permission-list dd { margin: 0; }
.audit-list li { padding: 8px 0; border-bottom: 1px solid var(--color-border, #d9e2ee); }
.audit-list time { display: block; opacity: .75; font-size: 12px; }
.audit-list pre { white-space: pre-wrap; margin: 4px 0; }
</style>
