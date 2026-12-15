<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1 class="page-title">插件中心</h1>
        <p class="page-subtitle">安装、审批和管理你的插件。</p>
      </div>
      <div class="actions">
        <button v-if="store.plugins.length" class="btn btn-secondary" type="button"
          :disabled="busy || exampleInstalled" @click="installExample">
          {{ exampleInstalled ? '单词闪卡已安装' : '安装单词闪卡' }}
        </button>
        <button class="btn btn-primary" type="button" :disabled="busy" @click="openInstall">
          安装插件
        </button>
      </div>
    </header>

    <section aria-labelledby="plugins-title" class="workspace">
      <div class="section-heading">
        <h2 id="plugins-title">我的插件</h2>
        <span v-if="store.plugins.length" class="section-count">共 {{ store.plugins.length }} 个插件</span>
      </div>
      <div v-if="installedPlugin" class="install-notice">
        <p role="status">
          {{ installedPlugin.name }}已安装。
          <template v-if="installedPlugin.status === 'PENDING_APPROVAL'">点击「审批」确认权限并启用，随后可从侧边栏打开。</template>
        </p>
        <button class="btn btn-ghost btn-sm" type="button" @click="installedId = null">关闭提示</button>
      </div>
      <p v-if="actionError" class="error" role="alert">{{ actionError }}</p>
      <p v-if="store.loading && !store.plugins.length" role="status">正在加载插件…</p>
      <p v-else-if="store.error" class="error" role="alert">
        {{ store.error }}
        <button class="btn btn-ghost btn-sm" type="button" @click="store.loadPlugins()">重试</button>
      </p>
      <div v-else-if="!store.plugins.length" class="card empty-state">
        <span class="plugin-icon" aria-hidden="true">🧩</span>
        <h3>还没有安装插件</h3>
        <p>从内置的艾宾浩斯单词闪卡开始，或安装自定义插件。</p>
        <ol class="lifecycle">
          <li>安装校验</li>
          <li>审批启用</li>
          <li>侧边栏独立运行</li>
        </ol>
        <div class="actions">
          <button class="btn btn-primary" type="button" :disabled="busy || exampleInstalled" @click="installExample">
            安装单词闪卡
          </button>
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="openInstall">
            自定义或外部嵌入
          </button>
        </div>
      </div>
      <template v-if="store.plugins.length">
        <div class="filters" role="group" aria-label="按插件状态筛选">
          <button v-for="filter in filters" :key="filter.status" class="btn btn-sm filter-pill" type="button"
            :class="selectedStatus === filter.status ? 'btn-primary' : 'btn-secondary'"
            :aria-pressed="selectedStatus === filter.status" @click="selectedStatus = filter.status">
            {{ filter.label }} <span>{{ filter.count }}</span>
          </button>
        </div>
        <p v-if="!visiblePlugins.length" class="filtered-empty" role="status">当前筛选下没有插件。</p>
        <ul v-else class="plugin-list">
          <li v-for="plugin in visiblePlugins" :key="plugin.id" class="card plugin-card">
            <div class="plugin-info">
              <span class="plugin-icon" aria-hidden="true">{{ plugin.icon || '🧩' }}</span>
              <div class="plugin-summary">
                <div class="plugin-title">
                  <h3>{{ plugin.name }}</h3>
                  <small>v{{ plugin.version }}</small>
                  <span class="badge badge-neutral">{{ pluginTypeLabels[plugin.pluginType] }}</span>
                  <span class="badge" :class="statusInfo[plugin.status].badge">{{ statusInfo[plugin.status].label }}</span>
                </div>
                <p>{{ plugin.description }}</p>
              </div>
            </div>
            <div class="actions">
              <button v-if="plugin.status === 'PENDING_APPROVAL'" class="btn btn-primary btn-sm" type="button"
                :disabled="busy" @click="showDetails(plugin.id, true)">审批</button>
              <RouterLink v-if="plugin.status === 'ENABLED' || plugin.status === 'PENDING_APPROVAL'"
                class="btn btn-sm" :class="plugin.status === 'ENABLED' ? 'btn-primary' : 'btn-secondary'"
                :to="{ name: 'plugin-view', params: { pluginId: plugin.id } }"
              >{{ plugin.status === 'ENABLED' ? '打开' : '预览' }}</RouterLink>
              <button v-if="plugin.status === 'DISABLED'" class="btn btn-primary btn-sm" type="button"
                :disabled="busy" @click="transition(plugin.id, 'enable')">启用</button>
              <button v-if="plugin.status === 'ENABLED'" class="btn btn-secondary btn-sm" type="button"
                :disabled="busy" @click="transition(plugin.id, 'disable')">停用</button>
              <button class="btn btn-ghost btn-sm" type="button" :disabled="busy"
                @click="showDetails(plugin.id)">日志</button>
              <button class="btn btn-ghost btn-sm error" type="button" :disabled="busy"
                @click="openUninstall(plugin)">卸载</button>
            </div>
          </li>
        </ul>
      </template>
    </section>

    <section class="core-strip" aria-labelledby="core-title">
      <h2 id="core-title"><span aria-hidden="true">🔒</span> 主干能力（只读锁定）</h2>
      <span v-if="coreLoading" role="status">正在加载主干能力…</span>
      <span v-else-if="coreError" class="error" role="alert">{{ coreError }}</span>
      <span v-else-if="!coreCapabilities.length">暂无主干能力</span>
      <ul v-else class="core-labels">
        <li v-for="capability in coreCapabilities" :key="capability.id"
          class="badge badge-neutral" :title="capability.description">{{ capability.name }}</li>
      </ul>
    </section>

    <div v-if="installOpen" class="overlay" @click.self="closeInstall" @keydown.esc="closeInstall">
      <form class="card dialog" role="dialog" aria-modal="true" aria-labelledby="install-title" @submit.prevent="submitInstall">
        <h2 id="install-title">安装插件</h2>
        <label class="form-field">
          <span class="form-label">安装方式</span>
          <select v-model="mode" class="select">
            <option value="bundle">自定义 Bundle</option>
            <option value="embed">外部嵌入</option>
          </select>
        </label>
        <template v-if="mode === 'bundle'">
          <div v-for="field in bundleFields" :key="field.key" class="form-field">
            <label :for="`bundle-${field.key}`" class="form-label">{{ field.label }}</label>
            <input :id="`bundle-${field.key}`" class="input" type="file" :accept="field.accept"
              :required="field.required" :aria-describedby="`bundle-${field.key}-file`"
              @change="selectFile(field.key, $event)">
            <span :id="`bundle-${field.key}-file`" class="form-hint" aria-live="polite">
              {{ formatFile(files[field.key]) ?? field.limit }}
            </span>
          </div>
        </template>
        <template v-else>
          <label class="form-field"><span class="form-label">标识</span>
            <input v-model.trim="embed.slug" class="input" required
              pattern="[a-z0-9][a-z0-9\-]{1,47}" placeholder="my-console"></label>
          <label class="form-field"><span class="form-label">显示名称</span>
            <input v-model.trim="embed.name" class="input" maxlength="120" required></label>
          <label class="form-field"><span class="form-label">简介</span>
            <textarea v-model.trim="embed.description" class="textarea" maxlength="500" required /></label>
          <label class="form-field"><span class="form-label">HTTPS 网址</span>
            <input v-model.trim="embed.url" class="input" type="url" required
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
      <section class="card dialog" role="dialog" aria-modal="true" aria-labelledby="detail-title">
        <h2 id="detail-title">{{ detail.name }} · {{ approving ? '审批' : '插件日志' }}</h2>
        <p v-if="approving" class="form-hint">确认插件权限后启用，随后可从侧边栏打开。</p>
        <div v-if="detail.manifest?.permissions" class="dialog-section">
          <h3>申请权限</h3>
          <dl class="permission-list">
            <dt>存储权限</dt><dd><span class="badge badge-neutral">{{ detail.manifest.permissions.storage }}</span></dd>
            <dt>网络权限</dt><dd><span class="badge badge-neutral">{{ detail.manifest.permissions.network }}</span></dd>
          </dl>
        </div>
        <p v-if="detail.externalUrl">嵌入网址 · {{ detail.externalUrl }}</p>
        <div v-if="detail.verificationLog" class="dialog-section">
          <div class="plugin-title">
            <h3>安装校验</h3>
            <span class="badge" :class="detail.verificationLog.ok ? 'badge-success' : 'badge-danger'">
              {{ detail.verificationLog.ok ? '已通过' : '校验失败' }}
            </span>
          </div>
          <ul v-if="detail.verificationLog.errors.length || detail.verificationLog.warnings.length" class="diagnostics">
            <li v-for="(line, index) in detail.verificationLog.errors" :key="`error-${index}`" class="error">错误 · {{ line }}</li>
            <li v-for="(line, index) in detail.verificationLog.warnings" :key="`warning-${index}`">警告 · {{ line }}</li>
          </ul>
        </div>
        <p v-if="detail.lastError" class="error">{{ detail.lastError }}</p>
        <template v-if="!approving">
          <h3>审计日志</h3>
          <p v-if="!detail.auditLogs.length" class="form-hint">暂无审计日志</p>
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
      <section class="card dialog" role="alertdialog" aria-modal="true" aria-labelledby="uninstall-title">
        <h2 id="uninstall-title">卸载 {{ removing.name }}？</h2>
        <p>这会永久删除该插件及其独立存储的数据。</p>
        <p v-if="dialogError" class="error" role="alert">{{ dialogError }}</p>
        <div class="actions dialog-actions">
          <button class="btn btn-secondary" type="button" :disabled="busy" @click="closeUninstall">取消</button>
          <button class="btn btn-danger" type="button" :disabled="busy" @click="uninstall">确认卸载</button>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import {
  isHttpsEmbed, pluginsApi, type CoreCapability, type PluginDetail, type PluginInstallRequest,
  type PluginStatus, type PluginType, type UserPlugin,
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
const bundleFields = [
  { key: 'manifest', label: 'manifest.json', accept: '.json,application/json', required: true, limit: '最大 512 KiB' },
  { key: 'backendCode', label: 'backend/handler.py', accept: '.py', required: true, limit: '最大 512 KiB' },
  { key: 'frontendHtml', label: '前端 HTML', accept: '.html,text/html', required: true, limit: '最大 256 KiB' },
  { key: 'schemaSql', label: 'schema.sql（可选）', accept: '.sql', required: false, limit: '最大 512 KiB' },
] as const
type BundleField = typeof bundleFields[number]['key']
const files = ref<Partial<Record<BundleField, File>>>({})
let ownerRevision = 0

const statusInfo = {
  ENABLED: { label: '已启用', filter: '已启用', badge: 'badge-success' },
  PENDING_APPROVAL: { label: '待审批', filter: '待审批', badge: 'badge-warning' },
  DISABLED: { label: '已停用', filter: '已停用', badge: 'badge-neutral' },
  FAILED: { label: '校验失败', filter: '异常', badge: 'badge-danger' },
} satisfies Record<PluginStatus, { label: string; filter: string; badge: string }>
const pluginTypeLabels: Record<PluginType, string> = {
  FULLSTACK_SANDBOX: '全栈沙箱',
  EXTERNAL_EMBED: '外部嵌入',
}
const selectedStatus = ref<PluginStatus | 'all'>('all')
const filters = computed(() => {
  const counts: Record<PluginStatus, number> = { ENABLED: 0, PENDING_APPROVAL: 0, DISABLED: 0, FAILED: 0 }
  for (const plugin of store.plugins) counts[plugin.status]++
  return [
    { status: 'all' as const, label: '全部', count: store.plugins.length },
    ...(Object.keys(statusInfo) as PluginStatus[]).map((status) => ({
      status, label: statusInfo[status].filter, count: counts[status],
    })),
  ]
})
const visiblePlugins = computed(() => selectedStatus.value === 'all'
  ? store.plugins
  : store.plugins.filter((plugin) => plugin.status === selectedStatus.value))
const exampleInstalled = computed(() => store.plugins.some((plugin) => plugin.slug === 'vocab-flashcards'))
const installedId = ref<string | null>(null)
const installedPlugin = computed(() => store.plugins.find((plugin) => plugin.id === installedId.value))

watch(() => auth.user?.id, async (owner, _old, onCleanup) => {
  ownerRevision++
  let current = true
  onCleanup(() => { current = false })
  busy.value = false
  installOpen.value = false
  detail.value = null
  removing.value = null
  actionError.value = ''
  selectedStatus.value = 'all'
  installedId.value = null
  files.value = {}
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

watch(mode, () => { files.value = {} })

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

async function saveInstallation(installation: Promise<UserPlugin>, isCurrent: () => boolean) {
  await store.savePlugin(() => installation)
  const plugin = await installation
  if (!isCurrent()) return
  selectedStatus.value = 'all'
  installedId.value = plugin.status === 'FAILED' ? null : plugin.id
}

function installExample() {
  if (exampleInstalled.value) return
  return perform((isCurrent) => saveInstallation(pluginsApi.installExample(), isCurrent))
}

function openInstall() {
  Object.assign(embed, { slug: '', name: '', description: '', url: '' })
  files.value = {}
  mode.value = 'bundle'
  dialogError.value = ''
  installOpen.value = true
}

function closeInstall() {
  if (!busy.value) installOpen.value = false
}

function selectFile(field: BundleField, event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (file) files.value[field] = file
  else delete files.value[field]
}

function formatFile(file: File | undefined) {
  if (!file) return
  const size = file.size < 1024 ? `${file.size} B` : `${(file.size / 1024).toFixed(1)} KiB`
  return `${file.name} · ${size}`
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

  const { manifest: manifestFile, backendCode: backend, frontendHtml: frontend, schemaSql: schema } = files.value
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
    await saveInstallation(pluginsApi.install(input), isCurrent)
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
    if (!isCurrent()) return
    if (action === 'approve') {
      detail.value = null
      if (installedId.value === id) installedId.value = null
    }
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
.workspace { display: grid; gap: 12px; }
.section-heading, .actions, .plugin-title, .filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.section-heading h2 { font-size: 17px; }
.section-count, .plugin-summary small, .plugin-summary p, .empty-state p, .filtered-empty {
  color: var(--color-text-secondary);
}
.filter-pill { border-radius: 999px; }
.filter-pill span { font-variant-numeric: tabular-nums; }

.empty-state { display: grid; justify-items: center; gap: 12px; padding: 36px 16px; text-align: center; }
.empty-state h3 { font-size: 18px; }
.empty-state p, .install-notice p, .plugin-summary p, .dialog p { margin: 0; }
.empty-state .actions { justify-content: center; }
.lifecycle {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 6px 20px;
  list-style: inside decimal;
  padding: 0;
  margin: 0 0 4px;
  font-size: 13px;
  color: var(--color-text-secondary);
}
.lifecycle li::marker { color: var(--color-primary); font-weight: 700; }

.install-notice {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
}
.filtered-empty { margin: 0; padding: 16px 0; }
.plugin-list, .audit-list, .core-labels { list-style: none; padding: 0; margin: 0; }
.plugin-list { display: grid; gap: 10px; }
.plugin-list .plugin-card { margin: 0; }
.plugin-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px 20px;
  padding: 16px;
}
.plugin-info { display: flex; align-items: flex-start; flex: 1 1 300px; gap: 12px; min-width: 0; }
.plugin-summary { min-width: 0; overflow-wrap: anywhere; }
.plugin-summary p { margin-top: 4px; }
.plugin-title h3 { font-size: 15px; }
.plugin-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 44px;
  height: 44px;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
  font-size: 22px;
}

.core-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  min-height: 52px;
  margin-top: 20px;
  padding: 8px 12px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: var(--color-surface);
}
.core-strip h2 { flex: none; font-size: 13px; }
.core-strip > span { overflow-wrap: anywhere; }
.core-labels { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 4px; }

.error { color: var(--color-danger); }
.overlay { position: fixed; z-index: 30; inset: 0; display: grid; place-items: center; background: #17253977; padding: 16px; }
.dialog { display: grid; gap: 14px; width: min(540px, 100%); max-height: 90dvh; overflow: auto; overflow-wrap: anywhere; }
.dialog h2 { font-size: 18px; }
.dialog h3 { font-size: 14px; }
.dialog .form-field { min-width: 0; margin: 0; }
.dialog-actions { justify-content: flex-end; }
.dialog-section { display: grid; gap: 8px; padding: 12px; border-radius: var(--radius-sm); background: var(--color-bg); }
.permission-list { display: grid; grid-template-columns: auto 1fr; align-items: center; gap: 4px 12px; margin: 0; }
.permission-list dd { margin: 0; }
.diagnostics { margin: 0; padding-left: 20px; }
.audit-list li { padding: 8px 0; border-top: 1px solid var(--color-border); }
.audit-list time { display: block; color: var(--color-text-secondary); font-size: 12px; }
.audit-list pre { white-space: pre-wrap; margin: 4px 0; }

@media (max-width: 640px) {
  .core-strip { align-items: flex-start; flex-direction: column; }
  .core-labels { justify-content: flex-start; }
}
</style>
