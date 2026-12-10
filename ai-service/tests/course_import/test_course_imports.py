from unittest.mock import AsyncMock

import httpx
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.api.course_imports import get_course_planner, get_lecture_generator, router
from app.core.settings import Settings, get_settings
from app.course_import.bilibili import BilibiliClient
from app.course_import.service import CoursePlanner, LectureGenerator
from app.search.models import WebSearchOutcome, WebSearchResult
from app.search.web_fetcher import SafeWebFetcher

BVID = 'BV1234567890'
HEADERS = {'X-Internal-Service-Token': 'test-token'}
BASE = {'ownerId': 'owner-1', 'spaceId': 'space-1', 'topic': 'Rust'}


def client_for(handler, model=None, search_results=()):
    transport = httpx.MockTransport(handler)
    search = AsyncMock()
    search.search.return_value = WebSearchOutcome(query='Rust', results=search_results)
    planner = CoursePlanner(
        BilibiliClient(transport=transport),
        SafeWebFetcher(transport=transport, resolver=lambda _: ['8.8.8.8']),
        search,
    )
    app = FastAPI()
    app.include_router(router)
    app.dependency_overrides[get_settings] = lambda: Settings(internal_service_token='test-token')
    app.dependency_overrides[get_course_planner] = lambda: planner
    app.dependency_overrides[get_lecture_generator] = lambda: LectureGenerator(model)
    return TestClient(app), search


def video_response(request):
    if request.url.path == '/x/web-interface/view':
        assert request.url.params['bvid'] == BVID
        return httpx.Response(200, json={'code': 0, 'data': {
            'title': 'Rust 视频', 'desc': '从安装到所有权',
            'pages': [
                {'page': 1, 'cid': 101, 'part': '安装', 'duration': 600},
                {'page': 2, 'cid': 102, 'part': '所有权', 'duration': 800},
            ],
        }})
    return httpx.Response(429)


def test_specified_sources_keep_parts_and_fetch_web_through_safe_fetcher():
    def handler(request):
        if request.url.host == 'api.bilibili.com':
            return video_response(request)
        assert request.url.host == 'github.com'
        return httpx.Response(200, text='安装 Rust 并运行 cargo check')

    client, search = client_for(handler)
    response = client.post('/internal/course-imports/preview', headers=HEADERS, json={
        **BASE, 'specifiedUrls': [f'https://www.bilibili.com/video/{BVID}',
                                  'https://github.com/rust-lang/book',
                                  'https://www.bilibili.com/video/BV-invalid'],
    })
    assert response.status_code == 200
    result = response.json()
    assert result['sourceMode'] == 'SPECIFIED_SOURCES'
    video, github, invalid = result['sources']
    assert video['pageCount'] == 2 and video['selected'] is True
    assert video['degradedReason']
    assert github['sourceType'] == 'GITHUB' and 'cargo check' in github['summary']
    assert invalid['selected'] is False
    nodes = [node for s in result['outline']['stages'] for m in s['modules'] for node in m['nodes']]
    assert len(result['outline']['stages']) >= 2
    parts = {v['page'] for node in nodes for v in node['videoResources']}
    assert parts == {1, 2}
    search.search.assert_not_awaited()


def test_discovery_replaces_missing_transcripts_with_more_web_sources():
    results = tuple(WebSearchResult(str(i), f'https://example.com/doc/{i}', 'Rust 资料', 1)
                    for i in range(4))

    def handler(request):
        assert request.url.host in {'api.bilibili.com', 'www.bilibili.com'}
        if '/search/' in request.url.path:
            return httpx.Response(200, json={'code': 0, 'data': {'result': [{'bvid': BVID}]}})
        return video_response(request)

    client, _ = client_for(handler, search_results=results)
    result = client.post('/internal/course-imports/preview', headers=HEADERS, json=BASE).json()
    assert [source['sourceType'] for source in result['sources']].count('WEB') == 4
    assert any('字幕' in warning for warning in result['warnings'])


def test_private_page_and_bilibili_redirect_are_rejected():
    transport = httpx.MockTransport(lambda _: httpx.Response(302, headers={
        'Location': 'http://127.0.0.1/private',
    }))
    planner = CoursePlanner(
        BilibiliClient(transport=transport),
        SafeWebFetcher(transport=transport, resolver=lambda h: ['127.0.0.1' if h == '127.0.0.1'
                                                                 else '8.8.8.8']),
        AsyncMock(),
    )
    app = FastAPI()
    app.include_router(router)
    app.dependency_overrides[get_settings] = lambda: Settings(internal_service_token='test-token')
    app.dependency_overrides[get_course_planner] = lambda: planner
    result = TestClient(app).post('/internal/course-imports/preview', headers=HEADERS, json={
        **BASE, 'specifiedUrls': ['https://example.com', f'https://www.bilibili.com/video/{BVID}'],
    }).json()
    assert all(not source['selected'] for source in result['sources'])


def test_internal_auth_and_deterministic_generation():
    client, _ = client_for(lambda _: (_ for _ in ()).throw(AssertionError('unexpected HTTP')))
    body = {**BASE, 'stageTitle': '基础', 'nodeTitle': '所有权', 'objectives': ['解释移动语义'],
            'sourceSnippets': ['Rust 参考资料']}
    assert client.post('/internal/course-imports/preview', json=BASE).status_code == 401
    assert client.post('/internal/course-imports/generate-content', json=body).status_code == 401
    first = client.post('/internal/course-imports/generate-content', headers=HEADERS, json=body)
    second = client.post('/internal/course-imports/generate-content', headers=HEADERS, json=body)
    assert first.status_code == 200 and first.json() == second.json()
    assert '## 练习' in first.json()['lectureMarkdown']
    assert '解释移动语义' in first.json()['lectureMarkdown']
    assert first.json()['warnings']


def test_live_generation_uses_model_and_recovers_from_failure():
    model = AsyncMock(return_value='# 所有权\n\n用示例解释移动语义。')
    client, _ = client_for(lambda _: httpx.Response(500), model=model)
    body = {
        **BASE, 'stageTitle': '基础', 'nodeTitle': '所有权', 'sourceSnippets': [{'text': '摘要'}],
    }
    response = client.post('/internal/course-imports/generate-content', headers=HEADERS, json=body)
    assert response.json()['warnings'] == []
    assert '移动语义' in response.json()['lectureMarkdown']
    model.assert_awaited_once()
    model.side_effect = TimeoutError
    response = client.post('/internal/course-imports/generate-content', headers=HEADERS, json=body)
    assert response.json()['warnings'] and '## 练习' in response.json()['lectureMarkdown']
