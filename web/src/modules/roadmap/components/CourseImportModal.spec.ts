import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import { http } from '@/services/http'
import CourseImportModal from './CourseImportModal.vue'

const preview = {
  importId: 'import-1',
  sources: [
    { id: 'src-1', sourceType: 'BILIBILI', title: 'Rust 视频', selected: true, degradedReason: '字幕不可用' },
    { id: 'src-2', sourceType: 'WEB', title: 'Rust 指南', selected: true },
    { id: 'src-3', sourceType: 'WEB', title: '失效链接', selected: false, degradedReason: '无法读取' },
  ],
  warnings: ['已使用公网资料补足'],
  outline: {
    title: 'Rust 学习路线', description: '理解所有权', stages: [
      { code: 'S1', title: '基础', modules: [{ code: 'M1', title: '基础语法', nodes: [
        { code: 'N1', title: '变量绑定' },
      ] }] },
    ],
  },
}

afterEach(() => vi.restoreAllMocks())

it('previews the outline and confirms only the selected sources', async () => {
  const result = { importId: 'import-1', spaceId: 'new-space', status: 'CONFIRMED', warnings: [] }
  const post = vi.spyOn(http, 'post').mockResolvedValueOnce({ data: preview })
    .mockResolvedValueOnce({ data: result })
  const wrapper = mount(CourseImportModal, { props: { spaceId: 'space-1' } })
  await wrapper.get('#course-import-topic').setValue(' Rust ')
  await wrapper.get('#course-import-goal').setValue('理解所有权')
  await wrapper.get('#course-import-links').setValue('https://example.com\n\nhttps://example.com')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(post).toHaveBeenNthCalledWith(1, '/api/course-imports/preview', {
    spaceId: 'space-1', topic: 'Rust', goal: '理解所有权', specifiedUrls: ['https://example.com'],
  })
  expect(wrapper.text()).toContain('字幕不可用')
  expect(wrapper.text()).toContain('已使用公网资料补足')
  expect(wrapper.text()).toContain('变量绑定')
  const sources = wrapper.findAll<HTMLInputElement>('input[type="checkbox"]')
  expect(sources[2].element.disabled).toBe(true)
  await sources[0].setValue(false)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(post).toHaveBeenNthCalledWith(2, '/api/course-imports/import-1/confirm', {
    selectedSourceIds: ['src-2'], createNewSpaceIfBuiltin: true,
  })
  expect(wrapper.emitted('imported')).toEqual([[result]])
  wrapper.unmount()
})

it('keeps the preview and selection available after a confirmation error', async () => {
  const post = vi.spyOn(http, 'post').mockResolvedValueOnce({ data: preview })
    .mockRejectedValueOnce(new Error('导入暂时失败'))
  const wrapper = mount(CourseImportModal)
  await wrapper.get('#course-import-topic').setValue('Rust')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role="alert"]').text()).toContain('确认导入失败')
  expect(wrapper.text()).toContain('变量绑定')
  expect(wrapper.findAll<HTMLInputElement>('input[type="checkbox"]')[0].element.checked).toBe(true)
  expect(post).toHaveBeenCalledTimes(2)
  wrapper.unmount()
})
