export type SlashCommandKind = 'command' | 'skill'

export interface SlashCommandDefinition {
  /** 规范名（不带斜杠），如 `btw`、`review-wrong`。 */
  name: string
  kind: SlashCommandKind
  description: string
  /** 中文等别名（含不带斜杠写法），匹配补全与解析时使用。 */
  aliases?: string[]
  /** 参数提示，如 `<问题>`；无参数命令可为空。 */
  argHint?: string
  /** 是否必须带参数才能执行（如 `/btw`）。 */
  requiresArgs?: boolean
  /** 流式进行中（working=true）是否允许执行。 */
  allowWhileWorking?: boolean
  /** 纯客户端命令（clear/stop/resume/file），不经 commands 端点执行回合。 */
  clientOnly?: boolean
}

export const FALLBACK_SLASH_CATALOG: SlashCommandDefinition[] = [
  { name: 'btw', kind: 'command', description: '旁问：不打断当前回复，临时问一句', aliases: ['旁问', '顺便问'], argHint: '<问题>', requiresArgs: true, allowWhileWorking: true },
  { name: 'compact', kind: 'command', description: '压缩上下文：把前序对话压缩为摘要', aliases: ['压缩', '压缩上下文'], allowWhileWorking: false },
  { name: 'status', kind: 'command', description: '查看当前会话状态', aliases: ['状态'], allowWhileWorking: true },
  { name: 'context', kind: 'command', description: '查看当前上下文与页面定位', aliases: ['上下文'], allowWhileWorking: true },
  { name: 'cost', kind: 'command', description: '查看本次花费与预算', aliases: ['费用', '花费', '消耗'], allowWhileWorking: true },
  { name: 'help', kind: 'command', description: '查看可用命令与技能', aliases: ['帮助'], allowWhileWorking: true },
  { name: 'clear', kind: 'command', description: '开始新对话', aliases: ['新对话', '清空'], clientOnly: true, allowWhileWorking: true },
  { name: 'stop', kind: 'command', description: '停止当前生成', aliases: ['停止'], clientOnly: true, allowWhileWorking: true },
  { name: 'resume', kind: 'command', description: '打开对话历史', aliases: ['历史', '恢复'], clientOnly: true, allowWhileWorking: true },
  { name: 'file', kind: 'command', description: '添加附件（图片或文件）', aliases: ['文件', '附件'], argHint: '<文件>', clientOnly: true, allowWhileWorking: true },
  { name: 'review-wrong', kind: 'skill', description: '复习错题', aliases: ['错题', '复习错题'], argHint: '[范围]' },
  { name: 'study-plan', kind: 'skill', description: '生成学习计划', aliases: ['学习计划', '计划'], argHint: '[目标]' },
  { name: 'quiz-me', kind: 'skill', description: '出题小测', aliases: ['出题', '测验', 'quiz'], argHint: '[主题]' },
]

/** 自动补全查询：仅 leading `/` 后无空白时成立。 */
export const SLASH_AUTOCOMPLETE_RE = /^\/([^\s]*)$/

/** 命令与参数分割：`/name args...`，args 可空。 */
export const SLASH_SPLIT_RE = /^\/(\S+)(?:\s+([\s\S]*))?$/

/** 解析补全查询（`/st` → `st`）；不是 leading-`/` 补全上下文时返回 null。 */
export function parseSlashQuery(input: string): { query: string } | null {
  const m = SLASH_AUTOCOMPLETE_RE.exec(input)
  if (!m) return null
  return { query: m[1]! }
}

/** 分割命令与参数（`/btw 为什么` → name=btw, args=为什么）。 */
export function splitSlashCommand(input: string): { name: string; args: string } | null {
  const m = SLASH_SPLIT_RE.exec(input)
  if (!m) return null
  return { name: m[1]!.toLowerCase(), args: (m[2] ?? '').trim() }
}

export function isSlashInput(input: string): boolean {
  return input.startsWith('/')
}

function norm(s: string): string {
  return s.trim().toLowerCase().replace(/^\//, '')
}

/** 按规范名或中文别名解析一条定义（大小写不敏感）。 */
function findSlashCommand(nameOrAlias: string, catalog: readonly SlashCommandDefinition[] = FALLBACK_SLASH_CATALOG): SlashCommandDefinition | undefined {
  const key = norm(nameOrAlias)
  if (!key) return undefined
  return catalog.find(d => norm(d.name) === key || (d.aliases ?? []).some(a => norm(a) === key))
}

/** 单条匹配：规范名/别名前缀或子串（中文别名子串匹配），大小写不敏感。空 query 匹配全部。 */
function matchesSlashQuery(def: SlashCommandDefinition, query: string): boolean {
  const q = norm(query)
  if (!q) return true
  const candidates = [def.name, ...(def.aliases ?? [])]
  return candidates.some(c => norm(c).includes(q))
}

export function filterSlashCommands(
  catalog: readonly SlashCommandDefinition[],
  query: string,
): SlashCommandDefinition[] {
  return catalog.filter(d => matchesSlashQuery(d, query))
}

export interface ResolvedSlashCommand {
  def: SlashCommandDefinition
  args: string
}

/** 解析用户输入为命令 + 参数（别名会归一到规范名定义）。 */
export function resolveSlashCommand(
  input: string,
  catalog: readonly SlashCommandDefinition[] = FALLBACK_SLASH_CATALOG,
): ResolvedSlashCommand | null {
  const split = splitSlashCommand(input)
  if (!split) return null
  const def = findSlashCommand(split.name, catalog)
  if (!def) return null
  return { def, args: split.args }
}

interface SlashCommandDescriptor {
  name: string
  category: 'system' | 'skill'
  description: string
  aliases: string[]
  argumentHint: string
  requiresArg: boolean
  allowWhileWorking: boolean
  execution: 'client' | 'server'
}

export function normalizeSlashCatalog(commands: unknown): SlashCommandDefinition[] {
  if (!Array.isArray(commands)) return FALLBACK_SLASH_CATALOG
  const catalog = new Map<string, SlashCommandDefinition>()
  for (const raw of commands) {
    const command = raw as Partial<SlashCommandDescriptor> | null
    if (typeof command?.name !== 'string' || !command.name) continue
    const fallback = FALLBACK_SLASH_CATALOG.find(item => item.name === command.name)
    catalog.set(command.name, {
      name: command.name,
      kind: command.category === 'skill' ? 'skill' : 'command',
      description: command.description ?? fallback?.description ?? command.name,
      aliases: [...new Set([...(command.aliases ?? []), ...(fallback?.aliases ?? [])])],
      argHint: command.argumentHint || fallback?.argHint,
      requiresArgs: command.requiresArg ?? fallback?.requiresArgs,
      allowWhileWorking: command.allowWhileWorking ?? fallback?.allowWhileWorking,
      clientOnly: command.execution === undefined ? fallback?.clientOnly : command.execution === 'client',
    })
  }
  for (const command of FALLBACK_SLASH_CATALOG) {
    if (!catalog.has(command.name)) catalog.set(command.name, command)
  }
  return [...catalog.values()]
}
