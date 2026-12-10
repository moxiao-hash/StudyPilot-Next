import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import NodeView from './NodeView.vue'
import { http } from '@/services/http'
import { roadmapApi } from '@/services/roadmap'
import type { RoadmapNode } from '@/types/roadmap'

vi.mock('@/services/roadmap', () => ({
  roadmapApi: {
    getNode: vi.fn(),
    getCurrentMap: vi.fn(),
    getNodeQuiz: vi.fn(),
    checkIn: vi.fn(),
    retryNodeQuiz: vi.fn(),
    quickVerification: vi.fn(),
  },
}))

const baseNode: RoadmapNode = {
  id: 'studypilot-java-ai-v2-spring-web-quickstart',
  code: 'spring-web-quickstart',
  order: 1,
  title: 'SpringBootWeb 快速入门',
  objectives: ['编写第一个 SpringBoot Controller 接口'],
  highFrequency: ['RestController 与 RequestMapping'],
  commonMistakes: ['忘记导入 web starter 依赖'],
  searchKeywords: ['SpringBootWeb 快速入门'],
  estimatedMinutes: 60,
  practiceMinutes: 30,
  difficulty: 'MEDIUM',
  required: true,
  prerequisiteCodes: [],
  availabilityStatus: 'AVAILABLE',
  learningStatus: 'NOT_STARTED',
  checkInStatus: 'MISSING',
  quizStatus: 'NOT_GENERATED',
  artifactStatus: 'NOT_REQUIRED',
  completionStatus: 'INCOMPLETE',
  diagnosticMastered: false,
  displayStatus: 'AVAILABLE',
  version: 0,
  videoResources: [
    {
      bvid: 'BV1yGydYEE3H',
      page: 28,
      title: 'Web入门-SpringBootWeb-快速入门',
      durationSeconds: 780,
    },
    {
      bvid: 'BV1yGydYEE3H',
      page: 29,
      title: 'Web入门-SpringBootWeb-入门程序解析',
      durationSeconds: 540,
    },
  ],
}

async function mountNode() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/roadmap', name: 'roadmap', component: { template: '<div />' } },
      { path: '/roadmap/modules/:id', name: 'roadmap-module', component: { template: '<div />' } },
      { path: '/roadmap/nodes/:id', name: 'roadmap-node', component: NodeView },
    ],
  })
  await router.push('/roadmap/nodes/studypilot-java-ai-v2-spring-web-quickstart')
  await router.isReady()
  return mount(NodeView, { global: { plugins: [router] } })
}

describe('NodeView embedded Bilibili video player', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    vi.mocked(roadmapApi.getNodeQuiz).mockRejectedValue({ response: { status: 404 } })
  })

  it('renders the embedded player and switches episodes when clicking playlist items', async () => {
    vi.mocked(roadmapApi.getNode).mockResolvedValue(baseNode)
    const wrapper = await mountNode()
    await flushPromises()

    const iframe = wrapper.get('iframe')
    expect(iframe.attributes('src')).toBe(
      'https://player.bilibili.com/player.html?bvid=BV1yGydYEE3H&p=28&autoplay=0&danmaku=0',
    )
    expect(wrapper.text()).toContain('当前播放：P28 · Web入门-SpringBootWeb-快速入门')

    const episodeButtons = wrapper.findAll('[data-testid="video-episode-btn"]')
    expect(episodeButtons).toHaveLength(2)
    await episodeButtons[1].trigger('click')

    expect(wrapper.get('iframe').attributes('src')).toBe(
      'https://player.bilibili.com/player.html?bvid=BV1yGydYEE3H&p=29&autoplay=0&danmaku=0',
    )
    expect(wrapper.text()).toContain('当前播放：P29 · Web入门-SpringBootWeb-入门程序解析')
  })

  it('omits the video block when the node has no videoResources', async () => {
    vi.mocked(roadmapApi.getNode).mockResolvedValue({ ...baseNode, videoResources: [] })
    const wrapper = await mountNode()
    await flushPromises()

    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(wrapper.find('[data-testid="video-playlist"]').exists()).toBe(false)
  })
})


describe('NodeView course import lectures', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    vi.mocked(roadmapApi.getNodeQuiz).mockRejectedValue({ response: { status: 404 } })
  })

  it('renders sanitized Markdown alongside the existing Bilibili player', async () => {
    vi.mocked(roadmapApi.getNode).mockResolvedValue({
      ...baseNode,
      contentGenerationStatus: 'READY',
      lectureMarkdown: '### 所有权示例\n\n**验证** <img onerror="alert(1)">',
    })
    const wrapper = await mountNode()
    await flushPromises()
    const lecture = wrapper.get('#node-self-study')
    expect(lecture.get('[data-testid="node-lecture"] .ai-markdown-message h3').text()).toBe('所有权示例')
    expect(lecture.get('[data-testid="node-lecture"] strong').text()).toBe('验证')
    expect(lecture.find('[onerror]').exists()).toBe(false)
    expect(lecture.get('iframe').attributes('src')).toContain('player.bilibili.com')
    expect(lecture.text()).not.toContain('生成本节站内讲义')
    wrapper.unmount()
  })

  it('generates a pending lecture, allows retry on FAILED and renders the result', async () => {
    vi.mocked(roadmapApi.getNode).mockResolvedValue({ ...baseNode, contentGenerationStatus: 'PENDING' })
    const post = vi.spyOn(http, 'post')
      .mockResolvedValueOnce({ data: { ...baseNode, contentGenerationStatus: 'FAILED' } })
      .mockResolvedValueOnce({ data: {
        ...baseNode, contentGenerationStatus: 'READY', lectureMarkdown: '**新讲义**',
      } })
    try {
      const wrapper = await mountNode()
      await flushPromises()
      const button = () => wrapper.get('[data-testid="generate-node-lecture"]')
      expect(button().text()).toContain('生成本节站内讲义')
      await button().trigger('click')
      await flushPromises()
      expect(button().text()).toContain('重新生成')
      await button().trigger('click')
      await flushPromises()
      expect(post).toHaveBeenCalledTimes(2)
      expect(post).toHaveBeenCalledWith(`/api/roadmaps/current/nodes/${baseNode.id}/generate-content`)
      expect(wrapper.get('#node-self-study strong').text()).toBe('新讲义')
      expect(wrapper.find('[data-testid="generate-node-lecture"]').exists()).toBe(false)
      wrapper.unmount()
    } finally {
      post.mockRestore()
    }
  })
})
