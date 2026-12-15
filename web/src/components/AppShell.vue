<template>
  <div class="shell">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-logo">✈</span>
        <span class="brand-name">StudyPilot</span>
      </div>
      <div class="space-switcher" data-testid="learning-space-switcher">
        <div class="space-switcher-label">学习空间</div>
        <div v-if="spacesStore.loading && !spacesStore.activeSpace" class="space-current">
          加载中…
        </div>
        <template v-else-if="spacesStore.activeSpace">
          <div class="space-current" data-testid="learning-space-current">
            <span class="space-current-name">{{ spacesStore.activeSpace.name }}</span>
            <span class="space-current-subject">{{ spacesStore.activeSpace.subject }}</span>
          </div>
          <select
            class="space-select"
            data-testid="learning-space-select"
            aria-label="切换学习空间"
            :value="spacesStore.activeSpace.id"
            :disabled="spacesStore.loading"
            @change="onSpaceChange"
          >
            <option
              v-for="space in spacesStore.spaces"
              :key="space.id"
              :value="space.id"
            >
              {{ space.name }} · {{ space.subject }}
            </option>
          </select>
        </template>
        <div v-else class="space-current">暂无学习空间</div>
        <button
          type="button"
          class="space-create-btn"
          data-testid="learning-space-create-button"
          @click="openCreateDialog"
        >
          + 新建学习空间
        </button>
        <div v-if="spacesStore.error" class="space-error" role="alert">
          {{ spacesStore.error }}
        </div>
      </div>
      <nav class="nav">
        <template v-for="group in visibleNavGroups" :key="group.title">
          <div class="nav-group-title">{{ group.title }}</div>
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            :class="{ active: isActive(item) }"
            :aria-label="item.label"
          >
            <span class="nav-icon" aria-hidden="true">{{ item.icon }}</span>
            <span>{{ item.label }}</span>
          </RouterLink>
        </template>
      </nav>
      <div class="sidebar-footer">
        <RouterLink v-if="auth.user?.role === 'ADMIN'" to="/admin/ai-models" class="nav-item">
          <span class="nav-icon" aria-hidden="true">🛠️</span>
          <span>管理后台</span>
        </RouterLink>
        <RouterLink
          to="/settings"
          class="nav-item"
          :class="{ active: route.path.startsWith('/settings') }"
          aria-label="设置"
        >
          <span class="nav-icon" aria-hidden="true">⚙️</span>
          <span>设置</span>
        </RouterLink>
      </div>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="topbar-title">{{ route.meta.title }}</div>
        <div class="spacer" />
        <RouterLink to="/notifications" class="topbar-bell" title="通知">🔔</RouterLink>
        <div class="topbar-user">
          <span class="avatar">{{ avatarLetter }}</span>
          <span class="username">{{ auth.user?.displayName ?? '' }}</span>
          <button class="btn btn-ghost btn-sm" @click="onLogout">退出</button>
        </div>
      </header>
      <main class="content">
        <router-view />
      </main>
    </div>
    <div
      v-if="showCreateDialog"
      class="space-dialog-mask"
      data-testid="learning-space-create-dialog"
      @click.self="closeCreateDialog"
    >
      <form class="space-dialog" role="dialog" aria-modal="true" aria-label="新建学习空间" @submit.prevent="onCreateSubmit">
        <h3 class="space-dialog-title">新建学习空间</h3>
        <div class="form-field">
          <label class="form-label" for="space-name">名称</label>
          <input
            id="space-name"
            v-model="createForm.name"
            class="input"
            data-testid="learning-space-name-input"
            placeholder="例如：Rust 系统编程"
            maxlength="120"
          />
        </div>
        <div class="form-field">
          <label class="form-label" for="space-subject">学科 / 主题</label>
          <input
            id="space-subject"
            v-model="createForm.subject"
            class="input"
            data-testid="learning-space-subject-input"
            placeholder="例如：Rust"
            maxlength="120"
          />
        </div>
        <div class="form-field">
          <label class="form-label" for="space-keywords">关键词（可选）</label>
          <input
            id="space-keywords"
            v-model="createForm.scopeKeywords"
            class="input"
            data-testid="learning-space-keywords-input"
            placeholder="例如：Rust, Cargo, Tokio, Async"
            maxlength="1000"
          />
        </div>
        <div class="form-field">
          <label class="form-label" for="space-description">简介（可选）</label>
          <input
            id="space-description"
            v-model="createForm.description"
            class="input"
            data-testid="learning-space-description-input"
            placeholder="例如：从所有权到异步网络编程"
            maxlength="1000"
          />
        </div>
        <div v-if="createError" class="space-error" role="alert">{{ createError }}</div>
        <div class="space-dialog-actions">
          <button
            type="button"
            class="btn btn-secondary"
            data-testid="learning-space-create-cancel"
            :disabled="creating"
            @click="closeCreateDialog"
          >
            取消
          </button>
          <button
            type="submit"
            class="btn btn-primary"
            data-testid="learning-space-create-submit"
            :disabled="creating"
          >
            创建学习空间
          </button>
        </div>
      </form>
    </div>
    <!-- 本地开发悬浮 Agent：仅本地回环+开发模式+已认证身份动态加载；正式构建为 null 且被构建树彻底排除 -->
    <component
      :is="FloatingAgentHost"
      v-if="FloatingAgentHost && isDevOfflineAgentAllowed && route.name !== 'plugin-creator'"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useLearningSpacesStore } from '@/stores/learningSpaces'
import { usePluginsStore } from '@/stores/plugins'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const spacesStore = useLearningSpacesStore()
const pluginsStore = usePluginsStore()

const showCreateDialog = ref(false)
const creating = ref(false)
const createError = ref<string | null>(null)
const createForm = ref({ name: '', subject: '', scopeKeywords: '', description: '' })

watch(
  () => [auth.restored, auth.user?.id] as const,
  ([restored, userId]) => {
    if (restored && userId) {
      void spacesStore.loadSpaces()
      void pluginsStore.loadPlugins()
    }
  },
  { immediate: true },
)

async function onSpaceChange(event: Event) {
  const spaceId = (event.target as HTMLSelectElement).value
  if (!spaceId) return
  await spacesStore.activateSpace(spaceId)
}

function openCreateDialog() {
  createForm.value = { name: '', subject: '', scopeKeywords: '', description: '' }
  createError.value = null
  showCreateDialog.value = true
}

function closeCreateDialog() {
  if (creating.value) return
  showCreateDialog.value = false
}

async function onCreateSubmit() {
  const name = createForm.value.name.trim()
  const subject = createForm.value.subject.trim()
  if (!name || !subject) {
    createError.value = '请填写学习空间名称与学科'
    return
  }
  creating.value = true
  createError.value = null
  try {
    const created = await spacesStore.createSpace({
      name,
      subject,
      activate: true,
      ...(createForm.value.scopeKeywords.trim()
        ? { scopeKeywords: createForm.value.scopeKeywords.trim() }
        : {}),
      ...(createForm.value.description.trim()
        ? { description: createForm.value.description.trim() }
        : {}),
    })
    if (!created) {
      createError.value = spacesStore.error ?? '创建学习空间失败，请稍后重试'
      return
    }
    showCreateDialog.value = false
  } finally {
    creating.value = false
  }
}

const isAgentRuntimeEnabled =
  import.meta.env.DEV || import.meta.env.VITE_AGENT_GATEWAY === 'http'

// 悬浮 Agent：DEV+回环 或 正式HTTP网关模式 + 已恢复的真实认证身份才挂载：
// 须 restored + 服务器恢复 user + 有效 accessToken（null/空串拒绝）。
const isDevOfflineAgentAllowed = computed(() =>
  Boolean(
    ((import.meta.env.DEV &&
      typeof window !== 'undefined' &&
      /^(localhost|127\.0\.0\.1|::1)$/.test(window.location.hostname)) ||
      import.meta.env.VITE_AGENT_GATEWAY === 'http') &&
    auth.restored &&
    auth.user !== null &&
    !!auth.accessToken
  )
)

const FloatingAgentHost: Component | null = isAgentRuntimeEnabled
  ? defineAsyncComponent(() => import('@/modules/floating-agent/FloatingAgentHost.vue'))
  : null

interface NavItem {
  to: string
  icon: string
  label: string
  exact?: boolean
}

const navGroups: Array<{ title: string; items: NavItem[] }> = [
  {
    title: '总览',
    items: [
      { to: '/dashboard', icon: '📊', label: '工作台', exact: true },
      { to: '/notifications', icon: '🔔', label: '通知' },
    ],
  },
  {
    title: '学习',
    items: [
      { to: '/roadmap', icon: '🧭', label: '学习路线' },
      { to: '/today', icon: '✅', label: '今日任务' },
      { to: '/materials', icon: '📚', label: '学习资料' },
      { to: '/wrong-questions', icon: '📝', label: '错题集' },
      { to: '/mastery', icon: '📈', label: '掌握度' },
    ],
  },
  {
    title: '扩展',
    items: [
      { to: '/plugins', icon: '🧩', label: '插件中心', exact: true },
      { to: '/plugins/create', icon: '✨', label: '创造模式' },
    ],
  },
  {
    title: '系统监测',
    items: [
      { to: '/activity', icon: '🧾', label: '执行与审计' },
      { to: '/assistant/health', icon: '🩺', label: '运行健康' },
    ],
  },
]

const visibleNavGroups = computed(() => {
  const items = pluginsStore.enabledPlugins.map((plugin) => ({
    to: router.resolve({ name: 'plugin-view', params: { pluginId: plugin.id } }).path,
    icon: plugin.icon,
    label: plugin.name,
    exact: true,
  }))
  return items.length ? [...navGroups, { title: '我的插件', items }] : navGroups
})

function isActive(item: NavItem): boolean {
  if (item.exact) return route.path === item.to
  return route.path === item.to || route.path.startsWith(item.to + '/')
}

const avatarLetter = computed(() =>
  (auth.user?.displayName ?? auth.user?.email ?? '?').slice(0, 1).toUpperCase(),
)

async function onLogout() {
  await auth.logout()
  void router.push({ name: 'login' })
}
</script>

<style scoped>
.shell {
  display: flex;
  min-height: 100vh;
}

.sidebar {
  width: 224px;
  flex-shrink: 0;
  background: var(--color-sidebar);
  color: var(--color-sidebar-text);
  display: flex;
  flex-direction: column;
  position: sticky;
  top: 0;
  height: 100vh;
  overflow-y: auto;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 20px 18px 16px;
}

.brand-logo {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: linear-gradient(135deg, #6366f1, #8b5cf6);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: #fff;
}

.brand-name {
  font-size: 16px;
  font-weight: 700;
  color: #fff;
  letter-spacing: 0.2px;
}

.space-switcher {
  padding: 0 14px 14px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
}

.space-switcher-label {
  font-size: 11px;
  letter-spacing: 0.08em;
  color: #5b6178;
  margin-bottom: 6px;
}

.space-current {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 14px;
  color: #fff;
  margin-bottom: 8px;
}

.space-current-subject {
  font-size: 12px;
  color: var(--color-sidebar-text);
}

.space-select {
  width: 100%;
  padding: 7px 8px;
  margin-bottom: 8px;
  border-radius: 8px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.06);
  color: #fff;
  font-size: 13px;
}

.space-create-btn {
  width: 100%;
  padding: 7px 8px;
  border-radius: 8px;
  border: 1px dashed rgba(255, 255, 255, 0.25);
  background: transparent;
  color: var(--color-sidebar-text);
  font-size: 13px;
  cursor: pointer;
}

.space-create-btn:hover {
  background: rgba(255, 255, 255, 0.06);
  color: #fff;
}

.space-error {
  margin-top: 8px;
  font-size: 12px;
  color: #fca5a5;
}

.space-dialog-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 18, 30, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 500;
  padding: 20px;
}

.space-dialog {
  background: var(--color-surface);
  border-radius: var(--radius);
  box-shadow: var(--shadow-lg);
  width: 100%;
  max-width: 480px;
  padding: 22px;
}

.space-dialog-title {
  font-size: 16px;
  margin: 0 0 14px;
}

.space-dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 20px;
}

.nav {
  flex: 1;
  padding: 4px 10px;
}

.nav-group-title {
  font-size: 11px;
  text-transform: uppercase;
  letter-spacing: 0.08em;
  color: #5b6178;
  padding: 14px 10px 6px;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  color: var(--color-sidebar-text);
  font-size: 14px;
  margin-bottom: 2px;
  transition: background 0.15s, color 0.15s;
}

.nav-item:hover {
  background: rgba(255, 255, 255, 0.06);
  color: #fff;
}

.nav-item.active {
  background: rgba(99, 102, 241, 0.22);
  color: #fff;
  font-weight: 600;
}

.nav-icon {
  width: 20px;
  text-align: center;
}

.sidebar-footer {
  padding: 10px;
  border-top: 1px solid rgba(255, 255, 255, 0.07);
}

.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.topbar {
  display: flex;
  align-items: center;
  gap: 12px;
  background: var(--color-surface);
  border-bottom: 1px solid var(--color-border);
  padding: 0 24px;
  height: 56px;
  position: sticky;
  top: 0;
  z-index: 10;
}

.topbar-title {
  font-size: 15px;
  font-weight: 600;
}

.topbar-bell {
  font-size: 17px;
  text-decoration: none;
}

.topbar-user {
  display: flex;
  align-items: center;
  gap: 8px;
}

.avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--color-primary);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 600;
}

.username {
  font-size: 13px;
  font-weight: 500;
}

.content {
  flex: 1;
}

@media (max-width: 768px) {
  .sidebar {
    width: 64px;
  }
  .brand-name,
  .nav-group-title,
  .nav-item span:not(.nav-icon) {
    display: none;
  }
  .nav-item {
    justify-content: center;
  }
}
</style>
