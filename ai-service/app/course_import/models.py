from typing import Annotated, Literal

from pydantic import Field, StringConstraints

from app.schemas.learning import JavaContractModel

BVID_PATTERN = r'^BV[0-9A-Za-z]{10}$'
Bvid = Annotated[str, StringConstraints(pattern=BVID_PATTERN)]
Topic = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=200)]


class PreviewRequest(JavaContractModel):
    owner_id: str
    space_id: str
    topic: Topic
    goal: str | None = Field(default=None, max_length=1000)
    specified_urls: list[str] | None = Field(default=None, max_length=20)
    scope_keywords: str | list[str] | None = None


class VideoResource(JavaContractModel):
    bvid: Bvid
    page: int = Field(ge=1)
    title: str
    duration_seconds: int | None = Field(default=None, ge=0)


class CourseSource(JavaContractModel):
    id: str
    source_type: Literal['BILIBILI', 'GITHUB', 'WEB']
    title: str
    url: str
    bvid: Bvid | None = None
    page_count: int | None = None
    summary: str = ''
    selected: bool = True
    degraded_reason: str | None = None


class OutlineItem(JavaContractModel):
    code: str
    order: int
    title: str


class OutlineNode(OutlineItem):
    objectives: list[str]
    high_frequency: list[str]
    common_mistakes: list[str]
    search_keywords: list[str]
    difficulty: Literal['EASY', 'MEDIUM', 'HARD']
    estimated_minutes: int
    practice_minutes: int
    video_resources: list[VideoResource]
    source_ids: list[str]


class OutlineModule(OutlineItem):
    summary: str
    nodes: list[OutlineNode]


class OutlineStage(OutlineItem):
    summary: str
    modules: list[OutlineModule]


class CourseOutline(JavaContractModel):
    title: str
    description: str
    stages: list[OutlineStage]


class CoursePreview(JavaContractModel):
    source_mode: Literal['SPECIFIED_SOURCES', 'AUTO_DISCOVERY']
    sources: list[CourseSource]
    outline: CourseOutline
    warnings: list[str]


class GenerateContentRequest(JavaContractModel):
    owner_id: str
    space_id: str
    topic: Topic
    stage_title: str
    node_title: str
    objectives: list[str] = Field(default_factory=list)
    search_keywords: list[str] = Field(default_factory=list)
    video_resources: list[VideoResource] = Field(default_factory=list)
    source_snippets: list[str | dict[str, str | None]] = Field(default_factory=list)


class GenerateContentResponse(JavaContractModel):
    lecture_markdown: str
    warnings: list[str] = Field(default_factory=list)
