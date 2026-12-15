<template>
  <article class="approval-card" data-testid="plugin-approval-card">
    <header>
      <span :class="['badge', pending ? 'badge-warning' : 'badge-success']">
        {{ pending ? '待审批' : '已启用' }}
      </span>
      <h3>{{ plugin.icon }} {{ plugin.name }}</h3>
      <p v-if="plugin.description">{{ plugin.description }}</p>
    </header>

    <p v-if="loading" role="status">正在加载审批详情…</p>
    <template v-if="detail">
      <dl class="approval-summary">
        <dt>数据存储</dt>
        <dd>{{ detail.manifest.permissions?.storage ?? '未声明' }}</dd>
        <dt>网络权限</dt>
        <dd>{{ detail.manifest.permissions?.network ?? '未声明' }}</dd>
        <template v-if="detail.externalUrl">
          <dt>外部网页</dt>
          <dd>{{ detail.externalUrl }}</dd>
        </template>
      </dl>

      <details v-if="detail.manifest.agentTools?.length">
        <summary>L2 工具（{{ detail.manifest.agentTools.length }}）</summary>
        <ul>
          <li v-for="tool in detail.manifest.agentTools" :key="tool.name">
            <strong>{{ tool.name }}</strong> {{ tool.description }}
            <code>{{ tool.route.method }} {{ tool.route.path }}</code>
          </li>
        </ul>
      </details>
      <p v-if="detail.lastError" role="status">{{ detail.lastError }}</p>
      <details v-if="verification" open>
        <summary>校验{{ verification.ok ? '通过' : '失败' }}</summary>
        <p v-if="verification.smoke?.ran">
          冒烟测试{{ verification.smoke.ok ? '通过' : '失败' }}
          {{ verification.smoke.route }} {{ verification.smoke.error }}
        </p>
        <ul v-if="verification.diagnostics?.length">
          <li v-for="(diagnostic, index) in verification.diagnostics" :key="index">
            <code>{{ diagnostic.file }}{{ diagnostic.line != null ? `:${diagnostic.line}` : '' }}</code>
            {{ diagnostic.message }}
            <div v-if="diagnostic.hint">{{ diagnostic.hint }}</div>
          </li>
        </ul>
        <ul v-if="verification.errors?.length || verification.warnings?.length">
          <li v-for="(message, index) in [...(verification.errors ?? []), ...(verification.warnings ?? [])]" :key="index">
            {{ message }}
          </li>
        </ul>
      </details>

      <iframe v-if="previewHtml" title="插件静态预览" sandbox="" referrerpolicy="no-referrer" :srcdoc="previewHtml" />
      <iframe v-else-if="previewUrl" title="外部网页预览" sandbox="" referrerpolicy="no-referrer" :src="previewUrl" />
    </template>

    <p v-if="error" role="alert">{{ error }}</p>
    <div class="approval-actions">
      <template v-if="pending">
        <button v-if="!detail && !loading" type="button" class="btn btn-secondary btn-sm" @click="loadDetail">
          重试加载
        </button>
        <button v-if="detail" type="button" class="btn btn-secondary btn-sm"
          data-testid="plugin-approval-preview" :disabled="previewLoading" @click="togglePreview">
          {{ previewLoading ? '正在加载预览…' : previewHtml || previewUrl ? '收起预览' : '静态预览' }}
        </button>
        <button type="button" class="btn btn-primary btn-sm" data-testid="plugin-approval-approve"
          :disabled="!detail || !verification?.ok || approving || blocked" @click="approve">
          {{ approving ? '正在批准…' : '批准并启用' }}
        </button>
      </template>
      <RouterLink v-else class="btn btn-primary btn-sm" :to="{ name: 'plugin-view', params: { pluginId: plugin.id } }">
        立即打开
      </RouterLink>
    </div>
  </article>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { isHttpsEmbed, pluginsApi, type PluginDetail, type UserPlugin } from '@/services/current/plugins'
import { describeError } from '@/services/http'
import { usePluginsStore } from '@/stores/plugins'

const props = defineProps<{ plugin: UserPlugin; blocked?: boolean }>()
const emit = defineEmits<{ approved: [id: string] }>()
const plugins = usePluginsStore()
const pending = computed(() => props.plugin.status === 'PENDING_APPROVAL')
const detail = ref<PluginDetail>()
const verification = computed(() => detail.value?.verificationLog)
const loading = ref(false)
const error = ref('')
const previewLoading = ref(false)
const previewHtml = ref('')
const previewUrl = ref('')
const approving = ref(false)
let revision = 0
const previewCsp = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'"

async function loadDetail() {
  const current = ++revision
  const id = props.plugin.id
  detail.value = undefined
  previewHtml.value = ''
  previewUrl.value = ''
  previewLoading.value = false
  loading.value = true
  error.value = ''
  try {
    const response = await pluginsApi.detail(id)
    if (current !== revision) return
    if (response.status !== 'PENDING_APPROVAL') {
      void plugins.loadPlugins()
      return
    }
    detail.value = response
  } catch (cause) {
    if (current === revision) error.value = describeError(cause)
  } finally {
    if (current === revision) loading.value = false
  }
}

watch(() => [props.plugin.id, props.plugin.updatedAt, props.plugin.status], () => {
  if (pending.value) void loadDetail()
  else {
    revision++
    previewHtml.value = ''
    previewUrl.value = ''
  }
}, { immediate: true })

onBeforeUnmount(() => { revision++ })

async function togglePreview() {
  if (previewHtml.value || previewUrl.value) {
    previewHtml.value = ''
    previewUrl.value = ''
    return
  }
  const current = revision
  previewLoading.value = true
  error.value = ''
  try {
    const frontend = await pluginsApi.frontend(props.plugin.id)
    if (current !== revision) return
    if (frontend.mode === 'IFRAME_BUNDLE' && frontend.html.trim()) {
      previewHtml.value = `<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${previewCsp}">${frontend.html}`
    } else if (frontend.mode === 'EXTERNAL_EMBED' && isHttpsEmbed(frontend.externalUrl)) {
      previewUrl.value = frontend.externalUrl
    } else {
      error.value = '插件未提供有效的前端入口'
    }
  } catch (cause) {
    if (current === revision) error.value = describeError(cause)
  } finally {
    if (current === revision) previewLoading.value = false
  }
}

async function approve() {
  if (!pending.value || !verification.value?.ok || approving.value || props.blocked) return
  const id = props.plugin.id
  const current = revision
  approving.value = true
  error.value = ''
  try {
    await plugins.savePlugin(async () => {
      const enabled = await pluginsApi.transition(id, 'approve')
      if (current === revision && enabled.status === 'ENABLED') emit('approved', enabled.id)
      return enabled
    })
  } catch (cause) {
    if (current === revision) error.value = describeError(cause)
  } finally {
    approving.value = false
  }
}
</script>

<style scoped>
.approval-card {
  display: grid;
  gap: 12px;
  padding: 16px;
  border: 1px solid var(--border, #e2e8f0);
  border-radius: 14px;
  background: var(--surface, #fff);
  overflow-wrap: anywhere;
}

h3 {
  margin: 6px 0 0;
  font-size: 16px;
}

p {
  margin: 0;
}

header p {
  color: var(--text-secondary, #475569);
}

.approval-summary {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 4px 14px;
  margin: 0;
}

.approval-summary dt, summary {
  font-weight: 600;
}

.approval-summary dd {
  margin: 0;
}

details ul {
  margin: 6px 0 0;
  padding-inline-start: 20px;
}

iframe {
  width: 100%;
  min-height: 250px;
  border: 1px solid var(--border, #e2e8f0);
  border-radius: 8px;
}

.approval-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

[role='alert'] {
  color: var(--danger, #b91c1c);
}
</style>
