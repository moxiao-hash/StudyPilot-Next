import { http } from '../http'

/**
 * 学习空间契约（Stage 1 冻结契约 `/api/learning-spaces`）。
 * 字段与后端 `LearningSpaceResponse` 一一对应，未归档空间由后端按
 * `active DESC, createdAt ASC` 排序返回。
 */
export type LearningSpaceType = 'BUILTIN_TEMPLATE' | 'CUSTOM'

export interface LearningSpace {
  id: string
  name: string
  subject: string
  description: string | null
  scopeKeywords: string | null
  spaceType: LearningSpaceType
  templateId: string | null
  userRoadmapId: string | null
  active: boolean
  archived: boolean
  createdAt: string
  updatedAt: string
}

export interface CreateLearningSpaceRequest {
  name: string
  subject: string
  description?: string
  scopeKeywords?: string
  activate?: boolean
}

export interface UpdateLearningSpaceRequest {
  name?: string
  subject?: string
  description?: string
  scopeKeywords?: string
}

export const learningSpacesApi = {
  listSpaces() {
    return http.get<LearningSpace[]>('/api/learning-spaces').then((r) => r.data)
  },
  getCurrentSpace() {
    return http.get<LearningSpace>('/api/learning-spaces/current').then((r) => r.data)
  },
  createSpace(body: CreateLearningSpaceRequest) {
    return http.post<LearningSpace>('/api/learning-spaces', body).then((r) => r.data)
  },
  activateSpace(spaceId: string) {
    return http
      .post<LearningSpace>(`/api/learning-spaces/${spaceId}/activate`)
      .then((r) => r.data)
  },
  updateSpace(spaceId: string, body: UpdateLearningSpaceRequest) {
    return http.patch<LearningSpace>(`/api/learning-spaces/${spaceId}`, body).then((r) => r.data)
  },
  archiveSpace(spaceId: string) {
    return http.delete<void>(`/api/learning-spaces/${spaceId}`).then((r) => r.data)
  },
}
