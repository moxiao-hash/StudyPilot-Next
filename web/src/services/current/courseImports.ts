import { http } from '../http'
import type { RoadmapNode, RoadmapVideoResource } from '@/types/roadmap'

export interface CourseImportPreviewRequest {
  spaceId?: string
  topic: string
  goal?: string
  specifiedUrls?: string[]
}

interface OutlineItem {
  code: string
  order: number
  title: string
}

interface OutlineNode extends OutlineItem {
  objectives: string[]
  highFrequency: string[]
  commonMistakes: string[]
  searchKeywords: string[]
  difficulty: RoadmapNode['difficulty']
  estimatedMinutes: number
  practiceMinutes: number
  videoResources: RoadmapVideoResource[]
  sourceIds: string[]
}

interface OutlineModule extends OutlineItem {
  summary: string
  nodes: OutlineNode[]
}

interface OutlineStage extends OutlineItem {
  summary: string
  modules: OutlineModule[]
}

export interface CourseImportOutline {
  title: string
  description: string
  stages: OutlineStage[]
}

interface CourseImportSource {
  id: string
  sourceType: 'BILIBILI' | 'GITHUB' | 'WEB'
  title: string
  url: string
  bvid?: string | null
  pageCount?: number | null
  summary?: string | null
  selected: boolean
  degradedReason?: string | null
}

export interface CourseImportPreview {
  importId: string
  spaceId: string
  status: 'WAITING_CONFIRMATION' | 'CONFIRMED' | 'FAILED'
  topic: string
  goal?: string | null
  sourceMode: 'SPECIFIED_SOURCES' | 'AUTO_DISCOVERY'
  sources: CourseImportSource[]
  outline: CourseImportOutline
  warnings: string[]
  createdAt: string
  updatedAt: string
}

export interface CourseImportConfirmRequest {
  selectedSourceIds?: string[]
  outline?: CourseImportOutline
  createNewSpaceIfBuiltin?: boolean
}

export interface CourseImportConfirmation {
  importId: string
  spaceId: string
  templateId: string
  userRoadmapId: string
  status: 'CONFIRMED'
  stageCount: number
  moduleCount: number
  nodeCount: number
  stage1ReadyNodeCount: number
  pendingNodeCount: number
  importedMaterialCount: number
  warnings: string[]
}

interface StageContentResult {
  stageId: string
  generatedNodeIds: string[]
  failedNodeIds: string[]
  totalNodes: number
}

const importsPath = '/api/course-imports'
const roadmapPath = '/api/roadmaps/current'

export async function previewCourseImport(body: CourseImportPreviewRequest) {
  return (await http.post<CourseImportPreview>(`${importsPath}/preview`, body)).data
}

export async function getCourseImport(importId: string) {
  return (await http.get<CourseImportPreview>(`${importsPath}/${encodeURIComponent(importId)}`)).data
}

export async function listCourseImports(spaceId?: string) {
  return (await http.get<CourseImportPreview[]>(importsPath, { params: { spaceId } })).data
}

export async function confirmCourseImport(importId: string, body: CourseImportConfirmRequest) {
  const path = `${importsPath}/${encodeURIComponent(importId)}/confirm`
  return (await http.post<CourseImportConfirmation>(path, body)).data
}

export async function generateNodeContent(nodeId: string) {
  const path = `${roadmapPath}/nodes/${encodeURIComponent(nodeId)}/generate-content`
  return (await http.post<RoadmapNode>(path)).data
}

export async function generateStageContent(stageId: string) {
  const path = `${roadmapPath}/stages/${encodeURIComponent(stageId)}/generate-content`
  return (await http.post<StageContentResult>(path)).data
}
