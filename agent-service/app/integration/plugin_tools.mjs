const string = { type: 'string' }
const object = { type: 'object' }
const bundle = { manifest: object, schemaSql: string, backendCode: string, frontendHtml: string }

export const pluginTools = [
  { name: 'plugin.inspect.list', description: '列出插件契约、模板和当前用户的插件。' },
  { name: 'plugin.inspect.query', description: '按主题读取契约、模板或当前用户的插件源码。',
    properties: { topic: string }, required: ['topic'] },
  { name: 'plugin.verify', description: '校验插件包，返回诊断。smoke 可试跑首个 GET。',
    properties: { ...bundle, smoke: { type: 'boolean' } }, required: ['manifest'] },
  { name: 'plugin.embed.analyze', description: '分析 HTTPS 网页能否嵌入并返回建议清单。',
    properties: { url: string, preferredName: string }, required: ['url'] },
  { name: 'plugin.install', description: '安装插件包，等待用户审批。',
    properties: bundle, required: ['manifest'] },
  { name: 'plugin.update', description: '原地更新插件并保留数据，成功后重新待审。',
    properties: { pluginId: string, ...bundle }, required: ['pluginId', 'manifest'] },
  { name: 'plugin.template.install', description: '安装内置示例 vocab-flashcards 或 pomodoro-timer。',
    properties: { exampleCode: string }, required: ['exampleCode'] },
  { name: 'plugin.tools.list', description: '列出当前用户已启用的 L2 插件工具。' },
  { name: 'plugin.tool.invoke', description: '按声明调用已启用的 L2 插件工具。',
    properties: { pluginSlug: string, toolName: string, arguments: object, spaceId: string },
    required: ['pluginSlug', 'toolName'] },
]
