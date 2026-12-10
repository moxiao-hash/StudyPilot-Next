import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useLearningSpacesStore } from './learningSpaces'
import { learningSpacesApi, type LearningSpace } from '@/services/current/learningSpaces'

vi.mock('@/services/current/learningSpaces', () => ({
  learningSpacesApi: {
    listSpaces: vi.fn(),
    getCurrentSpace: vi.fn(),
    createSpace: vi.fn(),
    activateSpace: vi.fn(),
    updateSpace: vi.fn(),
    archiveSpace: vi.fn(),
  },
}))

const javaSpace: LearningSpace = {
  id: 'space-java',
  name: 'Java + AI 全栈路线',
  subject: 'Java + AI',
  description: '默认内置的 Java + AI 全栈学习空间',
  scopeKeywords: 'Java, Spring Boot',
  spaceType: 'BUILTIN_TEMPLATE',
  templateId: 'tpl-java',
  userRoadmapId: 'roadmap-java',
  active: true,
  archived: false,
  createdAt: '2026-12-10T00:00:00Z',
  updatedAt: '2026-12-10T00:00:00Z',
}

const rustSpace: LearningSpace = {
  ...javaSpace,
  id: 'space-rust',
  name: 'Rust 系统编程',
  subject: 'Rust',
  description: '从所有权到异步网络编程',
  scopeKeywords: 'Rust, Cargo, Tokio',
  spaceType: 'CUSTOM',
  templateId: null,
  userRoadmapId: null,
  active: false,
}

function onBusinessChanged(handler: (e: Event) => void) {
  window.addEventListener('studypilot:business-data-changed', handler)
  return () => window.removeEventListener('studypilot:business-data-changed', handler)
}

describe('useLearningSpacesStore', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('loadSpaces populates spaces and derives activeSpace', async () => {
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace, rustSpace])
    const store = useLearningSpacesStore()

    const list = await store.loadSpaces()

    expect(list).toHaveLength(2)
    expect(store.activeSpace?.id).toBe('space-java')
    expect(store.error).toBeNull()
    expect(store.loading).toBe(false)
  })

  it('loadSpaces surfaces a readable error and keeps previous spaces', async () => {
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace])
    const store = useLearningSpacesStore()
    await store.loadSpaces()

    vi.mocked(learningSpacesApi.listSpaces).mockRejectedValueOnce(new Error('network down'))
    await store.loadSpaces()

    expect(store.spaces).toHaveLength(1)
    expect(store.error).toBeTruthy()
  })

  it('activateSpace switches active space and dispatches refresh event', async () => {
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace, rustSpace])
    vi.mocked(learningSpacesApi.activateSpace).mockResolvedValueOnce({
      ...rustSpace,
      active: true,
    })
    const events: Event[] = []
    const off = onBusinessChanged((e) => events.push(e))

    const store = useLearningSpacesStore()
    await store.loadSpaces()
    await store.activateSpace('space-rust')
    off()

    expect(learningSpacesApi.activateSpace).toHaveBeenCalledWith('space-rust')
    expect(store.activeSpace?.id).toBe('space-rust')
    expect(store.spaces.find((s) => s.id === 'space-java')?.active).toBe(false)
    expect(events).toHaveLength(1)
    const detail = (events[0] as CustomEvent<{ toolName?: string }>).detail
    expect(detail.toolName).toBe('learning-space.changed')
    expect(detail.toolName).not.toBe('navigation.resolve')
  })

  it('createSpace activates the new space by default and notifies refresh', async () => {
    const created: LearningSpace = { ...rustSpace, active: true }
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace])
    vi.mocked(learningSpacesApi.createSpace).mockResolvedValueOnce(created)
    const events: Event[] = []
    const off = onBusinessChanged((e) => events.push(e))

    const store = useLearningSpacesStore()
    await store.loadSpaces()
    const result = await store.createSpace({
      name: 'Rust 系统编程',
      subject: 'Rust',
      scopeKeywords: 'Rust, Cargo, Tokio',
      activate: true,
    })
    off()

    expect(result?.id).toBe('space-rust')
    expect(store.activeSpace?.id).toBe('space-rust')
    expect(events).toHaveLength(1)
  })

  it('updateSpace merges returned fields', async () => {
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace])
    vi.mocked(learningSpacesApi.updateSpace).mockResolvedValueOnce({
      ...javaSpace,
      name: 'Java + AI 进阶路线',
    })

    const store = useLearningSpacesStore()
    await store.loadSpaces()
    const updated = await store.updateSpace('space-java', { name: 'Java + AI 进阶路线' })

    expect(updated?.name).toBe('Java + AI 进阶路线')
    expect(store.spaces[0]?.name).toBe('Java + AI 进阶路线')
  })

  it('archiveSpace reloads spaces so auto-activated successor is reflected', async () => {
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([javaSpace, rustSpace])
    vi.mocked(learningSpacesApi.archiveSpace).mockResolvedValueOnce(undefined as never)
    vi.mocked(learningSpacesApi.listSpaces).mockResolvedValueOnce([
      { ...rustSpace, active: true },
    ])

    const store = useLearningSpacesStore()
    await store.loadSpaces()
    await store.archiveSpace('space-java')

    expect(learningSpacesApi.archiveSpace).toHaveBeenCalledWith('space-java')
    expect(store.spaces).toHaveLength(1)
    expect(store.activeSpace?.id).toBe('space-rust')
  })
})
