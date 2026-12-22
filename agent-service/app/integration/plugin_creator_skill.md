### 插件创造

1. 探测。先调 `plugin.inspect.list`，再用 `plugin.inspect.query` 按需读取契约、模板或当前用户的插件。外链先用 `plugin.embed.analyze`。
2. 设计。需求尚不清晰或用户要求提问确认时，优先调用 `ask_user_question` 一次发起 2–4 个精简的单选或多选问题，确认后再设计并构建插件包。确认最小功能、存储与权限。复用模板。从 L2 契约确认声明与路由。
3. 校验。用 `plugin.verify` 检查包。按 diagnostics 的文件、行号和 hint 修正。全栈带 GET 时用 smoke 冒烟一次，失败修正并复验。
4. 提交。新包用 `plugin.install`，内置示例用 `plugin.template.install`，已有插件用 `plugin.update` 保留数据。依据真实结果报告状态。请用户在对话卡预览和批准。
5. 使用。先用 `plugin.tools.list` 查已启用的 L2 声明，再用 `plugin.tool.invoke` 按声明调用。未经用户批准的插件不可调用。

全部动作走插件工具。禁止宿主文件、Shell、任意执行和全局配置改写。
