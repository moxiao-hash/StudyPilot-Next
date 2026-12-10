import re
from dataclasses import dataclass
from urllib.parse import urlsplit

import httpx
from pydantic import ValidationError

from app.course_import.models import BVID_PATTERN, VideoResource

BILIBILI_HOSTS = frozenset({'api.bilibili.com', 'www.bilibili.com'})
_API = 'https://api.bilibili.com'
_PUBLIC = 'https://www.bilibili.com'
_BVID = re.compile(BVID_PATTERN)


class BilibiliUnavailable(RuntimeError):
    pass


@dataclass(frozen=True)
class BilibiliVideo:
    bvid: str
    title: str
    description: str
    pages: list[VideoResource]
    subtitle_excerpt: str
    warning: str | None


def video_bvid(url: str) -> str:
    parsed = urlsplit(url)
    if parsed.scheme not in {'http', 'https'} or parsed.hostname not in BILIBILI_HOSTS:
        raise ValueError('请填写 www.bilibili.com 的 BV 视频完整链接')
    match = re.fullmatch(r'/video/([^/]+)/?', parsed.path)
    if not match or not _BVID.fullmatch(match[1]):
        raise ValueError('B站链接缺少有效的 BV 号')
    return match[1]


class BilibiliClient:
    def __init__(self, *, transport: httpx.AsyncBaseTransport | None = None) -> None:
        self._transport = transport

    async def _get(self, url: str, **params: str | int) -> dict:
        target = httpx.URL(url)
        if (
            target.scheme != 'https' or target.host not in BILIBILI_HOSTS
            or target.port not in {None, 443} or target.userinfo
        ):
            raise BilibiliUnavailable('B站资源地址不在允许范围内')
        try:
            async with httpx.AsyncClient(
                transport=self._transport, timeout=5, follow_redirects=False, trust_env=False,
                headers={'User-Agent': 'Mozilla/5.0', 'Referer': f'{_PUBLIC}/'},
            ) as client:
                response = await client.get(url, params=params or None)
                response.raise_for_status()
                payload = response.json()
        except httpx.HTTPStatusError as exc:
            if exc.response.status_code in {412, 429}:
                raise BilibiliUnavailable('B站请求被限制') from exc
            raise BilibiliUnavailable('B站资源暂时无法访问') from exc
        except (httpx.HTTPError, ValueError) as exc:
            raise BilibiliUnavailable('B站资源暂时无法读取') from exc
        if not isinstance(payload, dict):
            raise BilibiliUnavailable('B站返回了无法读取的内容')
        return payload

    async def _data(self, path: str, **params: str | int) -> dict:
        payload = await self._get(f'{_API}{path}', **params)
        if payload.get('code') in {-352, -412, -509}:
            raise BilibiliUnavailable('B站请求被限制')
        if payload.get('code') != 0 or not isinstance(payload.get('data'), dict):
            raise BilibiliUnavailable('B站资源暂时无法读取')
        return payload['data']

    async def search(self, keyword: str, *, limit: int = 2) -> list[str]:
        data = await self._data(
            '/x/web-interface/search/type', search_type='video', keyword=keyword, page=1,
        )
        results = data.get('result') or []
        if not isinstance(results, list):
            raise BilibiliUnavailable('B站搜索结果无法读取')
        return list(dict.fromkeys(
            item['bvid'] for item in results
            if isinstance(item, dict) and isinstance(item.get('bvid'), str)
            and _BVID.fullmatch(item['bvid'])
        ))[:limit]

    async def get_video(self, bvid: str) -> BilibiliVideo:
        if not _BVID.fullmatch(bvid):
            raise ValueError('BVID 格式无效')
        data = await self._data('/x/web-interface/view', bvid=bvid)
        try:
            title = data['title'].strip()
            if not title:
                raise ValueError('empty title')
            description = (data.get('desc') or '').strip()
            raw_pages = data.get('pages') or [{
                'page': 1, 'part': title, 'cid': data.get('cid'), 'duration': data.get('duration'),
            }]
            pages = [VideoResource(
                bvid=bvid, page=part['page'], title=part.get('part') or title,
                duration_seconds=part.get('duration'),
            ) for part in raw_pages]
            first_cid = raw_pages[0].get('cid')
        except (AttributeError, KeyError, TypeError, ValueError, ValidationError) as exc:
            raise BilibiliUnavailable('B站视频分集信息无法读取') from exc

        excerpt = ''
        warning = None
        try:
            if not isinstance(first_cid, int) or first_cid <= 0:
                raise BilibiliUnavailable('缺少字幕查询所需的分集信息')
            excerpt = await self._subtitle_excerpt(bvid, first_cid)
            if not excerpt:
                raise BilibiliUnavailable('未取得可用字幕')
        except BilibiliUnavailable as exc:
            warning = f'B站首集字幕不可用（{exc}），已使用视频简介与分集标题'
        return BilibiliVideo(bvid, title, description, pages, excerpt, warning)

    async def _subtitle_excerpt(self, bvid: str, cid: int) -> str:
        data = await self._data('/x/player/wbi/v2', bvid=bvid, cid=cid)
        subtitle = data.get('subtitle')
        if not isinstance(subtitle, dict) or not isinstance(subtitle.get('subtitles'), list):
            return ''
        urls = [entry['subtitle_url'] for entry in subtitle['subtitles']
                if isinstance(entry, dict) and isinstance(entry.get('subtitle_url'), str)]
        for url in urls:
            if url.startswith('//'):
                url = f'https:{url}'
            if urlsplit(url).hostname not in BILIBILI_HOSTS:
                continue
            payload = await self._get(url)
            lines = payload.get('body')
            if isinstance(lines, list):
                excerpt = ' '.join(line['content'] for line in lines[:40]
                                   if isinstance(line, dict)
                                   and isinstance(line.get('content'), str))
                if excerpt.strip():
                    return excerpt.strip()[:1200]
        return ''
