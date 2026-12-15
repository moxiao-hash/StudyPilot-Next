import pytest
from fastapi.testclient import TestClient

from app.api.main import create_app
from app.integration.worker import WorkerOpError
from tests.api.test_fastapi_basic import _create
from tests.fakes import FakeControlWorker


class SlashWorker(FakeControlWorker):
    replies = {
        "btw": {"text": "旁问回答"},
        "compact": {"compacted": True, "compactedItems": 3, "shadowedTokens": 80,
                    "tokensBefore": 100, "tokensAfter": 40, "summarySeq": 12},
        "contextInfo": {"messageCount": 4, "tokens": 90},
    }

    def call(self, op, params, timeout_seconds=None):
        if op in self.replies:
            self.calls.append((op, params))
            reply = self.replies[op]
            if isinstance(reply, Exception):
                raise reply
            return reply
        return super().call(op, params, timeout_seconds)


@pytest.fixture()
def session(tmp_path):
    app = create_app(state_dir=tmp_path, worker_factory=SlashWorker)
    with TestClient(app) as client:
        sid = _create(client)["session"]["sessionId"]
        worker = app.state.workers[sid]
        worker.replies = SlashWorker.replies.copy()
        yield client, sid, worker


def command(client, sid, name, **fields):
    return client.post(f"/agent/v1/sessions/{sid}/commands", json={"command": name, **fields})


def test_catalog_and_unknown_command(session):
    client, sid, _ = session
    rows = client.get("/agent/v1/commands").json()["commands"]
    assert {row["name"] for row in rows} == {
        "btw", "compact", "status", "context", "cost", "help",
        "clear", "stop", "resume", "file", "review-wrong", "study-plan", "quiz-me",
    }
    assert all(set(row) == {
        "name", "aliases", "description", "argumentHint", "requiresArg",
        "category", "source", "execution", "allowWhileWorking",
    } for row in rows)
    by_name = {row["name"]: row for row in rows}
    assert by_name["btw"]["requiresArg"] is True
    assert by_name["clear"]["allowWhileWorking"] is True
    assert {row["name"] for row in rows if row["execution"] == "client"} == {"clear", "stop", "resume", "file"}
    response = command(client, sid, "xxx")
    assert response.status_code == 404
    assert response.json() == {"code": "UNKNOWN_COMMAND", "message": "未知命令 /xxx，输入 /help 查看可用命令。"}


def test_btw_and_busy_commands_during_active_turn(session):
    client, sid, worker = session
    manager = client.app.state.manager
    manager.mark_running(sid, "turn-main")
    before = manager.snapshot(sid)
    assert command(client, sid, "btw", args="  ").status_code == 400
    response = command(client, sid, "/旁问", args="这是什么意思？")
    assert response.json() == {"ok": True, "command": "btw", "resultKind": "aside", "text": "旁问回答"}
    assert worker.calls[-1] == ("btw", {"sessionId": sid, "args": "这是什么意思？"})
    assert manager.snapshot(sid) == before
    for name in ("compact", "quiz-me"):
        response = command(client, sid, name)
        assert (response.status_code, response.json()["code"]) == (409, "SESSION_BUSY")


def test_compaction_results(session):
    client, sid, worker = session
    response = command(client, sid, "/CoMpAcT")
    assert response.json() == {
        "ok": True, "command": "compact", "resultKind": "compaction", "compacted": True,
        "summary": "已压缩 3 条较早历史（约 80 tokens）。",
        "meta": {"compactedItems": 3, "tokensBefore": 100, "tokensAfter": 40, "summarySeq": 12},
    }
    worker.replies["compact"] = {"compacted": False}
    assert command(client, sid, "压缩").json()["summary"] == "当前对话历史较短，暂无需压缩。"
    worker.replies["compact"] = WorkerOpError("compact", "SESSION_BUSY", "busy")
    response = command(client, sid, "compact")
    assert (response.status_code, response.json()["code"]) == (409, "SESSION_BUSY")


@pytest.mark.parametrize(("alias", "kind"), [("状态", "status"), ("上下文", "context"), ("额度", "cost"), ("帮助", "help")])
def test_cards(session, alias, kind):
    client, sid, _ = session
    card = command(client, sid, alias).json()
    assert set(card) == {"ok", "command", "resultKind", "cardKind", "title", "summary", "items", "markdown"}
    assert card["ok"] and card["command"] == card["cardKind"] == kind
    assert card["resultKind"] == "system_card"
    assert card["title"] and card["summary"] and card["items"] and card["markdown"]
    if kind == "context":
        assert {"label": "上下文消息", "value": 4} in card["items"]
    if kind == "help":
        assert "/quiz-me" in card["markdown"]


def test_context_fallback(session):
    client, sid, worker = session
    client.app.state.manager.append_event(sid, "event-1", "TURN_STARTED", {})
    for alive in (True, False):
        worker._alive = alive
        worker.replies["contextInfo"] = WorkerOpError("contextInfo", "UPSTREAM_FAILED", "unsupported")
        assert {"label": "已记录事件", "value": 1} in command(client, sid, "context").json()["items"]


@pytest.mark.parametrize(("alias", "name", "guidance", "args"), [
    ("错题复盘", "review-wrong", "归因", "递归"),
    ("学习计划", "study-plan", "验收", "递归"),
    ("出题自测", "quiz-me", "答案", ""),
])
def test_skill_uses_normal_turn_with_clean_display(session, alias, name, guidance, args):
    client, sid, worker = session
    result = command(client, sid, alias, args=args, messageId="msg-skill-0001").json()
    assert result["ok"] and result["command"] == name and result["resultKind"] == "skill_turn"
    assert result["turn"]["turnId"] == "turn-fake0001"
    op, payload = worker.calls[-1]
    assert op == "prompt" and guidance in payload["content"]
    if args:
        assert args in payload["content"]
    messages = client.app.state.manager.snapshot(sid)["userMessages"]
    assert messages[0]["content"] == f"/{name} {args}".strip()
