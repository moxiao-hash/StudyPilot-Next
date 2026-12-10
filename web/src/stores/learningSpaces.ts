import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { describeError } from '@/services/http'
import {
  learningSpacesApi,
  type CreateLearningSpaceRequest,
  type LearningSpace,
  type UpdateLearningSpaceRequest,
} from '@/services/current/learningSpaces'

/**
 * 派发现有业务数据变更事件：当前视图（Dashboard、路线、资料等）通过
 * `useBusinessDataRefresh` / 悬浮 Agent 监听同一事件静默刷新。
 * `toolName` 不能是 `navigation.resolve`，否则会被当作纯跳转忽略。
 */
export function dispatchLearningDataChanged(spaceId?: string): void {
  if (typeof window === 'undefined') return
  window.dispatchEvent(
    new CustomEvent('studypilot:business-data-changed', {
      detail: {
        toolName: 'learning-space.changed',
        data: spaceId ? { spaceId } : {},
      },
    }),
  )
}

export const useLearningSpacesStore = defineStore('learningSpaces', () => {
  const spaces = ref<LearningSpace[]>([])
  const loading = ref(false)
  const error = ref<string | null>(null)

  const activeSpace = computed<LearningSpace | null>(
    () => spaces.value.find((s) => s.active) ?? spaces.value[0] ?? null,
  )

  function mergeSpace(updated: LearningSpace): void {
    const index = spaces.value.findIndex((s) => s.id === updated.id)
    if (index >= 0) {
      spaces.value = spaces.value.map((s) => (s.id === updated.id ? { ...s, ...updated } : s))
    } else {
      spaces.value = [updated, ...spaces.value]
    }
  }

  function markActive(spaceId: string): void {
    spaces.value = spaces.value.map((s) => ({ ...s, active: s.id === spaceId }))
  }

  async function loadSpaces(): Promise<LearningSpace[]> {
    loading.value = true
    error.value = null
    try {
      const list = await learningSpacesApi.listSpaces()
      spaces.value = Array.isArray(list) ? list : []
      return spaces.value
    } catch (err) {
      error.value = describeError(err)
      return spaces.value
    } finally {
      loading.value = false
    }
  }

  async function createSpace(payload: CreateLearningSpaceRequest): Promise<LearningSpace | null> {
    loading.value = true
    error.value = null
    try {
      const created = await learningSpacesApi.createSpace(payload)
      mergeSpace(created)
      if (payload.activate !== false) {
        markActive(created.id)
      }
      dispatchLearningDataChanged(created.id)
      return created
    } catch (err) {
      error.value = describeError(err)
      return null
    } finally {
      loading.value = false
    }
  }

  async function activateSpace(spaceId: string): Promise<void> {
    if (spaceId === activeSpace.value?.id) return
    loading.value = true
    error.value = null
    try {
      const updated = await learningSpacesApi.activateSpace(spaceId)
      if (updated && typeof updated === 'object' && 'id' in updated) {
        mergeSpace(updated)
        markActive(updated.id)
      } else {
        // 后端未返回空间体时以列表为准重新同步激活状态。
        await loadSpaces()
      }
      dispatchLearningDataChanged(spaceId)
    } catch (err) {
      error.value = describeError(err)
    } finally {
      loading.value = false
    }
  }

  async function updateSpace(
    spaceId: string,
    payload: UpdateLearningSpaceRequest,
  ): Promise<LearningSpace | null> {
    loading.value = true
    error.value = null
    try {
      const updated = await learningSpacesApi.updateSpace(spaceId, payload)
      mergeSpace(updated)
      return updated
    } catch (err) {
      error.value = describeError(err)
      return null
    } finally {
      loading.value = false
    }
  }

  async function archiveSpace(spaceId: string): Promise<void> {
    loading.value = true
    error.value = null
    try {
      await learningSpacesApi.archiveSpace(spaceId)
      // 归档当前空间时后端会自动激活另一个空间，故重新拉取列表同步状态。
      await loadSpaces()
      dispatchLearningDataChanged(spaceId)
    } catch (err) {
      error.value = describeError(err)
    } finally {
      loading.value = false
    }
  }

  return {
    spaces,
    activeSpace,
    loading,
    error,
    loadSpaces,
    createSpace,
    activateSpace,
    updateSpace,
    archiveSpace,
  }
})
