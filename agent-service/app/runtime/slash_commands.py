"""Slash command catalog and curated learning instructions."""

import json
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class SlashCommand:
    name: str
    aliases: tuple[str, ...]
    description: str
    argument_hint: str = ""
    requires_arg: bool = False
    category: str = "system"
    source: str = "builtin"
    execution: str = "server"
    allow_while_working: bool = True
    instructions: str = ""

    def descriptor(self) -> dict:
        return {
            "name": self.name,
            "aliases": list(self.aliases),
            "description": self.description,
            "argumentHint": self.argument_hint,
            "requiresArg": self.requires_arg,
            "category": self.category,
            "source": self.source,
            "execution": self.execution,
            "allowWhileWorking": self.allow_while_working,
        }


def _load_skill(name: str) -> SlashCommand:
    path = Path(__file__).with_name("skills") / f"{name}.md"
    _, frontmatter, instructions = path.read_text(encoding="utf-8").split("---\n", 2)
    # The bundled YAML frontmatter uses JSON flow syntax.
    metadata = json.loads(frontmatter)
    if metadata["name"] != name or metadata["user-invocable"] is not True or not instructions.strip():
        raise ValueError(f"Invalid slash skill: {path}")
    return SlashCommand(
        name, tuple(metadata["aliases"]), metadata["description"], metadata["argument-hint"],
        category="skill", source="skill", allow_while_working=False, instructions=instructions.strip(),
    )


COMMANDS = (
    SlashCommand("btw", ("旁问",), "基于当前对话临时提问", "问题", requires_arg=True),
    SlashCommand("compact", ("压缩",), "压缩较早的对话历史", allow_while_working=False),
    SlashCommand("status", ("状态",), "查看当前会话与模型状态"),
    SlashCommand("context", ("上下文",), "查看当前上下文用量"),
    SlashCommand("cost", ("费用", "额度"), "查看模型额度与请求次数"),
    SlashCommand("help", ("帮助",), "列出可用命令与学习技能"),
    SlashCommand("clear", ("新对话", "清空"), "开始新对话", execution="client"),
    SlashCommand("stop", ("停止",), "停止正在执行的回复", execution="client"),
    SlashCommand("resume", ("历史", "恢复"), "打开对话历史", execution="client"),
    SlashCommand("file", ("附件",), "选择文件附件", execution="client"),
    *(_load_skill(name) for name in ("review-wrong", "study-plan", "quiz-me")),
)
_BY_NAME = {
    label.casefold(): command for command in COMMANDS for label in (command.name, *command.aliases)
}


def normalize_command(raw: str) -> SlashCommand | None:
    return _BY_NAME.get(raw.strip().removeprefix("/").casefold())
