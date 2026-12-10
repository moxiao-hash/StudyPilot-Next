"""StudyPilot 的垂直学习范围和联网检索策略。

这些规则集中放在一个模块中，避免计划 Agent、知识问答和后续测验功能
分别维护一套容易漂移的产品边界。
"""

from dataclasses import dataclass

STUDYPILOT_SCOPE = (
    "Java、Spring Boot、MySQL、Vue/TypeScript、Python/FastAPI、"
    "DeepSeek API、LangChain/LangGraph、RAG/Qdrant/Tavily、Git/Docker"
)

STUDYPILOT_SCOPE_POLICY = (
    f"StudyPilot 仅服务于当前 Java + AI 项目的技术栈学习：{STUDYPILOT_SCOPE}。"
    "不要把它扩展成通用学科或泛兴趣学习平台。"
    "教程类资料优先黑马程序员，并使用官方文档交叉验证；"
    "版本、兼容性、当前 API 等时效事实优先官方文档。"
)


@dataclass(frozen=True)
class LearningScope:
    """当前学习空间的学科范围。

    ``is_builtin_java_ai`` 为真（或未传 scope，即默认调用）时保持原有
    Java + AI 内置路线的检索策略；任意自定义空间则按其 ``subject``
    泛化，绝不注入 Java 专属来源。
    """

    subject: str
    scope_keywords: str | None = None
    is_builtin_java_ai: bool = False


def build_scope_policy(scope: LearningScope | None = None) -> str:
    """生成当前学习空间的范围策略文案。

    无参、内置 Java + AI 空间返回历史固定策略（100% 向后兼容）；
    自定义空间返回按学科泛化的策略。
    """

    if scope is None or scope.is_builtin_java_ai:
        return STUDYPILOT_SCOPE_POLICY
    subject = scope.subject.strip() or "当前学科"
    keywords = (scope.scope_keywords or "").strip()
    scope_text = f"（范围关键词：{keywords}）" if keywords else ""
    return (
        f"StudyPilot 当前学习空间的学科为：{subject}{scope_text}。"
        "请围绕该学科组织学习内容，不要混入无关学科；"
        "教程类资料优先选择与该学科相关的中文课程与官方文档交叉验证；"
        "版本、兼容性、当前 API 等时效事实优先官方文档。"
    )


FRESH_FACT_MARKERS = (
    "当前",
    "最新",
    "版本",
    "官方",
    "发布",
    "api",
    "today",
    "latest",
    "current",
    "version",
    "release",
)

TUTORIAL_MARKERS = (
    "教程",
    "课程",
    "视频",
    "学习资料",
    "学习路线",
    "路线图",
    "推荐资料",
    "怎么学",
    "tutorial",
    "course",
    "video",
    "roadmap",
)


def needs_fresh_facts(query: str) -> bool:
    """判断问题是否需要优先查询最新或官方事实。"""

    lowered = query.lower()
    return any(marker in lowered for marker in FRESH_FACT_MARKERS)


def is_tutorial_query(query: str) -> bool:
    """判断用户是否明确在寻找课程、视频或学习路线。"""

    lowered = query.lower()
    return any(marker in lowered for marker in TUTORIAL_MARKERS)


def build_learning_web_query(query: str, *, scope: LearningScope | None = None) -> str:
    """为教程检索增加来源优先提示，但不改写版本事实查询。

    版本问题应让搜索服务优先命中官方资料，不能因为一句话同时包含
    “教程”就被限定在某一家课程来源中。

    无参或内置 Java + AI 空间保持历史行为（黑马程序员优先）；
    自定义空间按学科泛化为 ``B站 {subject} {query}``，且绝不注入
    ``黑马程序员 itheima``。时效/版本查询在所有空间下保持原样。
    """

    if needs_fresh_facts(query):
        return query
    if not is_tutorial_query(query):
        return query
    if scope is None or scope.is_builtin_java_ai:
        return f"黑马程序员 itheima B站 {query}"
    subject = scope.subject.strip()
    if not subject:
        return query
    return f"B站 {subject} {query}"
