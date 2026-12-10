import asyncio
import json
import re
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from urllib.parse import urlsplit

import httpx

from app.course_import.bilibili import BilibiliClient, BilibiliUnavailable, video_bvid
from app.course_import.models import (
    CourseOutline,
    CoursePreview,
    CourseSource,
    GenerateContentRequest,
    GenerateContentResponse,
    OutlineModule,
    OutlineNode,
    OutlineStage,
    PreviewRequest,
    VideoResource,
)
from app.search.service import SearchProvider
from app.search.web_fetcher import SafeWebFetcher

_VIDEO_TARGET = 2
_TOTAL_TARGET = 4


@dataclass
class SourceMaterial:
    source: CourseSource
    videos: list[VideoResource] = field(default_factory=list)


def _web_type(host: str) -> str:
    return (
        'GITHUB' if host in {'github.com', 'www.github.com', 'raw.githubusercontent.com'}
        else 'WEB'
    )


def _is_bilibili(host: str) -> bool:
    return host == 'bilibili.com' or host.endswith('.bilibili.com') or host == 'b23.tv'


class CoursePlanner:
    def __init__(self, videos: BilibiliClient, web: SafeWebFetcher, search: SearchProvider) -> None:
        self._videos = videos
        self._web = web
        self._search = search

    async def preview(self, body: PreviewRequest) -> CoursePreview:
        warnings: list[str] = []
        specified = list(dict.fromkeys(url.strip() for url in body.specified_urls or []
                                       if url.strip()))
        if specified:
            semaphore = asyncio.Semaphore(5)

            async def load(url: str) -> SourceMaterial:
                async with semaphore:
                    return await self._specified(url)

            materials = await asyncio.gather(*(load(url) for url in specified))
        else:
            materials, warnings = await self._discover(body)
        for index, material in enumerate(materials, start=1):
            source = material.source
            source.id = f'src-{index}'
            if source.degraded_reason:
                warnings.append(f'{source.title}：{source.degraded_reason}')
        if not any(material.source.selected for material in materials):
            warnings.append('未取得可用来源，大纲暂按主题和学习目标编排。')
        return CoursePreview(
            source_mode='SPECIFIED_SOURCES' if specified else 'AUTO_DISCOVERY',
            sources=[material.source for material in materials],
            outline=_build_outline(body, materials),
            warnings=warnings,
        )

    async def _video(self, bvid: str) -> SourceMaterial:
        video = await self._videos.get_video(bvid)
        summary = '\n'.join(filter(None, [video.description[:800], video.subtitle_excerpt]))
        return SourceMaterial(CourseSource(
            id='', source_type='BILIBILI', title=video.title[:240],
            url=f'https://www.bilibili.com/video/{video.bvid}', bvid=video.bvid,
            page_count=len(video.pages), summary=summary, degraded_reason=video.warning,
        ), video.pages)

    async def _specified(self, url: str) -> SourceMaterial:
        title = url[:160]
        try:
            host = urlsplit(url).hostname or ''
        except ValueError:
            host = ''
        source = CourseSource(id='', source_type=_web_type(host), title=title, url=url)
        if _is_bilibili(host):
            source.source_type = 'BILIBILI'
            try:
                return await self._video(video_bvid(url))
            except (BilibiliUnavailable, ValueError) as exc:
                source.degraded_reason = str(exc)
        else:
            try:
                source.summary = (
                    (await self._web.fetch(url)).decode(errors='replace').strip()[:1500]
                )
                source.title = (host + urlsplit(url).path).rstrip('/')[:160]
                if not source.summary:
                    raise ValueError('empty page')
                return SourceMaterial(source)
            except (httpx.HTTPError, OSError, ValueError):
                source.degraded_reason = '网页正文无法安全读取，请检查链接是否公开且可访问'
        source.selected = False
        return SourceMaterial(source)

    async def _discover(self, body: PreviewRequest) -> tuple[list[SourceMaterial], list[str]]:
        scope = body.scope_keywords or []
        if isinstance(scope, str):
            scope = [scope]
        query = ' '.join(filter(None, [body.topic, body.goal, *scope]))[:400]
        (videos, warnings), outcome = await asyncio.gather(
            self._discover_videos(body.topic),
            self._search.search(f'{query} 官方文档 入门教程 GitHub'),
        )
        usable_video_count = sum(not video.source.degraded_reason for video in videos)
        web_target = _TOTAL_TARGET - usable_video_count
        if usable_video_count < _VIDEO_TARGET:
            warnings.append('B站可用带字幕视频不足，本次优先用公网资料补足，仍保留可播放的视频。')
        warnings.extend(outcome.warnings)
        materials = list(videos)
        seen_urls = set()
        for result in outcome.results:
            if len(seen_urls) >= web_target:
                break
            try:
                url = urlsplit(result.url)
                host = url.hostname or ''
            except ValueError:
                continue
            if (url.scheme not in {'http', 'https'} or not host or url.username is not None
                    or _is_bilibili(host) or result.url in seen_urls):
                continue
            seen_urls.add(result.url)
            materials.append(SourceMaterial(CourseSource(
                id='', source_type=_web_type(host), title=result.title[:240] or host,
                url=result.url, summary=result.snippet[:1500],
            )))
        if len(seen_urls) < web_target:
            warnings.append(f'本次取得 {len(seen_urls)} 条公网资料，少于计划的 {web_target} 条。')
        return materials, warnings

    async def _discover_videos(self, topic: str) -> tuple[list[SourceMaterial], list[str]]:
        try:
            bvids = await self._videos.search(f'{topic} 教程', limit=_VIDEO_TARGET)
        except BilibiliUnavailable as exc:
            return [], [f'B站搜索暂不可用（{exc}）。']
        results = await asyncio.gather(*(self._video(bvid) for bvid in bvids),
                                       return_exceptions=True)
        videos = []
        warnings = []
        for result in results:
            if isinstance(result, BilibiliUnavailable):
                warnings.append(f'部分 B站视频无法读取（{result}）。')
            elif isinstance(result, BaseException):
                raise result
            else:
                videos.append(result)
        return videos, warnings


def _build_outline(body: PreviewRequest, materials: list[SourceMaterial]) -> CourseOutline:
    sources = [material for material in materials if material.source.selected]
    reference_ids = [material.source.id for material in sources]
    nodes = [_node(1, f'{body.topic}：入门与准备', body.topic, reference_ids)]
    for material in sources:
        source = material.source
        if material.videos:
            for offset in range(0, len(material.videos), 5):
                videos = material.videos[offset:offset + 5]
                nodes.append(_node(len(nodes) + 1, videos[0].title, body.topic,
                                   [source.id], videos))
        else:
            nodes.append(_node(len(nodes) + 1, source.title, body.topic, [source.id]))
    nodes.append(_node(len(nodes) + 1, f'{body.topic}：综合练习与复盘', body.topic, reference_ids))
    stages = []
    for order, title, summary, stage_nodes in [
        (1, '基础入门', '明确学习目标与先备知识，完成第一个学习单元。', nodes[:2]),
        (2, '深入学习与实践', '研读补充来源，完成练习并复盘。', nodes[2:]),
    ]:
        if not stage_nodes:
            continue
        stages.append(OutlineStage(
            code=f'S{order}', order=order, title=title, summary=summary,
            modules=[OutlineModule(code=f'M{order}', order=1, title=title, summary=summary,
                                   nodes=[node.model_copy(update={'order': index})
                                          for index, node in enumerate(stage_nodes, 1)])],
        ))
    return CourseOutline(
        title=f'{body.topic}学习路线',
        description=body.goal or f'围绕 {body.topic} 从入门学习到综合练习。', stages=stages,
    )


def _node(
    order: int, title: str, topic: str, source_ids: list[str],
    videos: list[VideoResource] | None = None,
) -> OutlineNode:
    minutes = max(20, (sum(video.duration_seconds or 0 for video in videos or []) + 59) // 60)
    return OutlineNode(
        code=f'N{order}', order=order, title=title[:200],
        objectives=[f'用自己的话概括「{title[:120]}」的关键概念，并完成一个可验证的练习。'],
        high_frequency=[], common_mistakes=[],
        search_keywords=list(dict.fromkeys([topic, title[:120]])),
        difficulty='EASY' if order == 1 else 'MEDIUM',
        estimated_minutes=minutes + 15, practice_minutes=15,
        video_resources=videos or [], source_ids=source_ids,
    )


LectureModel = Callable[[str], Awaitable[str]]


class LectureGenerator:
    def __init__(self, model: LectureModel | None) -> None:
        self._model = model

    async def generate(self, body: GenerateContentRequest) -> GenerateContentResponse:
        if self._model is not None:
            data = body.model_dump(mode='json', by_alias=True, exclude={'owner_id', 'space_id'})
            try:
                async with asyncio.timeout(20):
                    lecture = (
                        await self._model(json.dumps(data, ensure_ascii=False)[:18000])
                    ).strip()
                if lecture:
                    return GenerateContentResponse(lecture_markdown=lecture)
            except Exception:
                # An unavailable provider must not prevent the roadmap from being created.
                pass
        warning = '实时模型暂不可用，已提供结构化自学讲义。'
        return GenerateContentResponse(lecture_markdown=_fallback_lecture(body), warnings=[warning])


def _markdown_text(value: str) -> str:
    return re.sub(r'([\\`*_{}\[\]<>()#!|~])', r'\\\1', ' '.join(value.split()))


def _fallback_lecture(body: GenerateContentRequest) -> str:
    title = _markdown_text(body.node_title)
    objectives = body.objectives or [f'梳理「{body.node_title}」的核心概念和应用条件。']
    lines = [f'# {title}', '', f'{_markdown_text(body.topic)} · {_markdown_text(body.stage_title)}',
             '', '## 学习目标', *[f'- {_markdown_text(item)}' for item in objectives],
             '', '## 学习步骤',
             '1. 先列出需要理解的概念、前置条件和待验证的问题。',
             '2. 用一份参考资料找出可复现的例子，记录输入、操作与预期结果。',
             '3. 独立重做例子，改变一个条件，解释结果为什么发生变化。']
    if body.search_keywords:
        lines.extend(['', '检索关键词：' + '、'.join(map(_markdown_text, body.search_keywords))])
    lines.extend(['', '## 练习', f'- 围绕「{title}」写一个最小示例或画一张流程图。',
                  '- 记录一个边界情况、验证步骤和观察结果。', '', '## 自检',
                  '- 能否脱离资料解释本节概念，并指出它在例子中解决了什么问题？'])
    notes = [snippet if isinstance(snippet, str) else (
        snippet.get('snippet') or snippet.get('summary') or snippet.get('text') or ''
    ) for snippet in body.source_snippets[:8]]
    references = [f'- {_markdown_text(note[:600])}' for note in notes if note.strip()]
    references.extend(
        f'- [{_markdown_text(video.title)}（P{video.page}）]'
        f'(https://www.bilibili.com/video/{video.bvid}?p={video.page})'
        for video in body.video_resources[:20]
    )
    if references:
        lines.extend(['', '## 参考资料', *references])
    return '\n'.join(lines)
