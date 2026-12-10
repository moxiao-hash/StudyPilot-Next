<template>
  <dialog ref="dialog" class="course-import" aria-labelledby="course-import-title" @cancel.prevent="close">
    <form :aria-busy="busy" @submit.prevent="submit">
      <h2 id="course-import-title">AI 搜学建课</h2>
      <template v-if="!preview">
        <label for="course-import-topic">学习主题</label>
        <input id="course-import-topic" v-model="topic" class="input" maxlength="200" required autofocus />
        <label for="course-import-goal">学习目标（可选）</label>
        <textarea id="course-import-goal" v-model="goal" class="textarea" rows="2" maxlength="1000" />
        <label for="course-import-links">指定来源（可选）</label>
        <textarea
          id="course-import-links" v-model="links" class="textarea" rows="3"
          aria-describedby="course-import-links-hint"
        />
        <p id="course-import-links-hint" class="muted">
          每行一个 B 站视频、GitHub 或网页链接，最多 20 个。留空时自动搜学。
        </p>
      </template>
      <template v-else>
        <fieldset :disabled="busy">
          <legend>选择要导入的来源</legend>
          <p v-if="!preview.sources.length" class="muted">本次没有找到可导入的来源。</p>
          <ul v-else class="course-import__sources">
            <li v-for="source in preview.sources" :key="source.id">
              <label>
                <input
                  v-model="selectedIds" type="checkbox" :value="source.id"
                  :disabled="!source.selected && !!source.degradedReason"
                />
                <span>
                  <strong>{{ source.title }}</strong>
                  <span class="muted"> · {{ sourceLabels[source.sourceType] }}<template v-if="source.pageCount"> · {{ source.pageCount }} 集</template></span>
                </span>
              </label>
              <a v-if="safeLink(source.url)" :href="source.url" target="_blank" rel="noopener noreferrer">查看原文</a>
              <p v-if="source.degradedReason" class="muted">{{ source.degradedReason }}</p>
            </li>
          </ul>
        </fieldset>
        <ul v-if="preview.warnings.length" class="course-import__warnings" aria-label="搜学提示">
          <li v-for="(warning, index) in preview.warnings" :key="index">{{ warning }}</li>
        </ul>
        <section aria-labelledby="course-import-outline">
          <h3 id="course-import-outline" ref="outlineHeading" tabindex="-1">{{ preview.outline.title }}</h3>
          <p v-if="preview.outline.description" class="muted">{{ preview.outline.description }}</p>
          <ol class="course-import__outline">
            <li v-for="stage in preview.outline.stages" :key="stage.code">
              <strong>{{ stage.title }}</strong>
              <ul>
                <li v-for="module in stage.modules" :key="module.code">
                  {{ module.title }}
                  <ul><li v-for="node in module.nodes" :key="node.code">{{ node.title }}</li></ul>
                </li>
              </ul>
            </li>
          </ol>
        </section>
        <p class="muted">导入时生成第一阶段讲义，后续阶段可按需生成。</p>
      </template>
      <p v-if="error" class="alert alert-danger" role="alert">{{ error }}</p>
      <div class="course-import__actions">
        <button class="btn btn-secondary" type="button" :disabled="busy" @click="close">取消</button>
        <button v-if="preview" class="btn btn-secondary" type="button" :disabled="busy" @click="edit">
          修改条件
        </button>
        <button class="btn btn-primary" type="submit" :disabled="busy || !topic.trim()">
          {{ preview ? (busy ? '正在导入并生成讲义…' : '确认导入并建课') : (busy ? '正在搜学…' : '预览来源和大纲') }}
        </button>
      </div>
    </form>
  </dialog>
</template>

<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import {
  confirmCourseImport, previewCourseImport,
  type CourseImportConfirmation, type CourseImportPreview,
} from '@/services/current/courseImports'
import { describeError } from '@/services/http'

const props = defineProps<{ spaceId?: string }>()
const emit = defineEmits<{ close: []; imported: [result: CourseImportConfirmation] }>()
const topic = ref('')
const goal = ref('')
const links = ref('')
const preview = ref<CourseImportPreview | null>(null)
const selectedIds = ref<string[]>([])
const busy = ref(false)
const error = ref('')
const dialog = ref<HTMLDialogElement | null>(null)
const outlineHeading = ref<HTMLElement | null>(null)
const sourceLabels = { BILIBILI: 'B 站', GITHUB: 'GitHub', WEB: '网页' }

onMounted(() => dialog.value?.showModal?.())

function close() {
  if (!busy.value) emit('close')
}

async function edit() {
  preview.value = null
  error.value = ''
  await nextTick()
  dialog.value?.querySelector<HTMLInputElement>('#course-import-topic')?.focus()
}

function safeLink(value: string): boolean {
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password
  } catch {
    return false
  }
}

async function submit() {
  if (busy.value || !topic.value.trim()) return
  error.value = ''
  const specifiedUrls = [...new Set(links.value.split(/\r?\n/).map((link) => link.trim()).filter(Boolean))]
  if (!preview.value && specifiedUrls.length > 20) {
    error.value = '最多可填写 20 个不同的链接。'
    return
  }
  if (!preview.value && specifiedUrls.some((link) => !safeLink(link))) {
    error.value = '请每行填写一个完整的 HTTP 或 HTTPS 链接。'
    return
  }
  busy.value = true
  try {
    if (preview.value) {
      const result = await confirmCourseImport(preview.value.importId, {
        selectedSourceIds: selectedIds.value,
        createNewSpaceIfBuiltin: true,
      })
      emit('imported', result)
    } else {
      const result = await previewCourseImport({
        spaceId: props.spaceId,
        topic: topic.value.trim(),
        goal: goal.value.trim() || undefined,
        specifiedUrls: specifiedUrls.length ? specifiedUrls : undefined,
      })
      selectedIds.value = result.sources.filter((source) => source.selected).map((source) => source.id)
      preview.value = result
      await nextTick()
      outlineHeading.value?.focus()
    }
  } catch (cause) {
    const prefix = preview.value ? '确认导入失败' : '生成预览失败'
    error.value = `${prefix}。${describeError(cause)}`
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.course-import {
  width: min(640px, calc(100% - 32px));
  max-height: calc(100% - 32px);
  padding: 22px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius);
  background: var(--color-surface, Canvas);
  color: var(--color-text, CanvasText);
}
.course-import::backdrop { background: rgba(15, 23, 42, .55); }
.course-import form { display: grid; gap: 10px; }
.course-import h2, .course-import h3, .course-import p { margin: 0; }
.course-import fieldset { min-width: 0; margin: 0; padding: 0; border: 0; }
.course-import legend { font-weight: 650; }
.course-import__sources { display: grid; gap: 8px; padding: 0; list-style: none; }
.course-import__sources li { padding: 8px; border: 1px solid var(--color-border); border-radius: 8px; }
.course-import__sources label { display: flex; gap: 8px; overflow-wrap: anywhere; }
.course-import__sources p, .course-import__sources a { margin-inline-start: 24px; }
.course-import__outline, .course-import__warnings { padding-inline-start: 24px; }
.course-import__actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
</style>
