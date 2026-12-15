import { http } from '../http'

export type PluginType = 'FULLSTACK_SANDBOX' | 'EXTERNAL_EMBED'
export type PluginStatus = 'PENDING_APPROVAL' | 'ENABLED' | 'DISABLED' | 'FAILED'
export type PluginMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export interface UserPlugin {
  id: string
  slug: string
  name: string
  version: string
  description: string
  icon: string
  pluginType: PluginType
  status: PluginStatus
  externalUrl?: string | null
  approvedAt?: string | null
  createdAt: string
  updatedAt: string
}

export interface CoreCapability {
  id: string
  name: string
  description: string
}

export interface PluginDiagnostic {
  code: string
  file: string
  line: number | null
  message: string
  hint: string
}

export interface PluginVerification {
  ok: boolean
  errors: string[]
  warnings: string[]
  diagnostics?: PluginDiagnostic[]
  smoke?: { ran: boolean; ok: boolean; route: string | null; status: number | null; error: string | null } | null
}

export interface PluginAgentTool {
  name: string
  description: string
  route: { method: PluginMethod; path: string }
  inputSchema?: Record<string, unknown>
}

export interface PluginInspectCatalog {
  coreCapabilities: CoreCapability[]
  templates: { code: string; slug: string; name: string }[]
  topics: string[]
  installedPlugins: UserPlugin[]
}

export interface PluginEmbedAnalysis {
  url: string
  host: string
  title: string | null
  embeddable: boolean
  frameWarning: string | null
  suggestedManifest: Record<string, unknown>
}

export interface PluginDetail extends UserPlugin {
  manifest: {
    permissions?: { storage: string; network: string }
    backend?: { routes: { method: PluginMethod; path: string; summary: string }[] } | null
    agentTools?: PluginAgentTool[]
  }
  verificationLog: PluginVerification
  lastError?: string | null
  auditLogs: {
    id: string
    action: string
    status: string
    detail: unknown
    createdAt: string
  }[]
}

export interface PluginInstallRequest {
  manifest: Record<string, unknown>
  schemaSql?: string
  backendCode?: string
  frontendHtml?: string
}

export type PluginFrontend =
  | { mode: 'IFRAME_BUNDLE'; html: string }
  | { mode: 'EXTERNAL_EMBED'; externalUrl: string }

export interface PluginInvokeRequest {
  method: PluginMethod
  path: string
  query?: Record<string, unknown>
  body?: unknown
}

export interface PluginInvokeResult {
  status: number
  body: unknown
  headers: Record<string, string>
  logs: string[]
}

const base = '/api/plugins'
const endpoint = (id: string) => `${base}/${encodeURIComponent(id)}`

export function isHttpsEmbed(url: unknown): url is string {
  if (typeof url !== 'string' || !/^https:\/\/[^/?#]/u.test(url) || /[\s\\\x00-\x1f\x7f]/u.test(url)) return false
  try {
    const parsed = new URL(url)
    return parsed.protocol === 'https:' && Boolean(parsed.hostname)
      && !parsed.username && !parsed.password && parsed.port !== '0'
  } catch {
    return false
  }
}

export const pluginsApi = {
  list: () => http.get<UserPlugin[]>(base).then((response) => response.data),
  coreCapabilities: () => http.get<CoreCapability[]>(`${base}/core-capabilities`)
    .then((response) => response.data),
  detail: (id: string) => http.get<PluginDetail>(endpoint(id)).then((response) => response.data),
  install: (input: PluginInstallRequest) => http.post<PluginDetail>(`${base}/install`, input)
    .then((response) => response.data),
  inspectList: () => http.get<PluginInspectCatalog>(`${base}/inspect/list`).then((response) => response.data),
  inspectQuery: (topic: string) => http.get<unknown>(`${base}/inspect/query`, { params: { topic } })
    .then((response) => response.data),
  verify: (input: PluginInstallRequest & { smoke?: boolean }) =>
    http.post<PluginVerification>(`${base}/verify`, input).then((response) => response.data),
  update: (id: string, input: PluginInstallRequest) =>
    http.put<PluginDetail>(endpoint(id), input).then((response) => response.data),
  analyzeEmbed: (input: { url: string; preferredName?: string }) =>
    http.post<PluginEmbedAnalysis>(`${base}/analyze-embed`, input).then((response) => response.data),
  listAgentTools: () => http.get<(PluginAgentTool & { pluginId: string; pluginSlug: string })[]>(`${base}/agent-tools`)
    .then((response) => response.data),
  invokeAgentTool: (pluginSlug: string, toolName: string, input: {
    arguments?: Record<string, unknown>
    spaceId?: string
  } = {}) => http.post<PluginInvokeResult>(
    `${base}/agent-tools/${encodeURIComponent(pluginSlug)}/${encodeURIComponent(toolName)}/invoke`, input,
  ).then((response) => response.data),
  installExample: (code = 'vocab-flashcards') => http.post<PluginDetail>(`${base}/install-example/${encodeURIComponent(code)}`)
    .then((response) => response.data),
  transition: (id: string, action: 'approve' | 'enable' | 'disable') =>
    http.post<PluginDetail>(`${endpoint(id)}/${action}`).then((response) => response.data),
  uninstall: (id: string) => http.delete<void>(endpoint(id)).then((response) => response.data),
  frontend: (id: string) => http.get<PluginFrontend>(`${endpoint(id)}/frontend`)
    .then((response) => response.data),
  invoke: (id: string, input: PluginInvokeRequest) =>
    http.post<PluginInvokeResult>(`${endpoint(id)}/invoke`, input).then((response) => response.data),
}
