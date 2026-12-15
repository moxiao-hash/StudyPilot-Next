import shutil
import subprocess
import time

import pytest
from pathlib import Path

from app.integration.worker import WorkerOpError
from tests.api.test_slash_commands import command
from tests.integration.test_control_channel import (
    _create, _events, _prompt, _wait_for_terminal, chain_env, client,
)


def test_offline_btw_during_stream_and_native_compaction(client, chain_env):
    sid = _create(client)["session"]["sessionId"]
    assert command(client, sid, "压缩").json()["compacted"] is False
    assert _prompt(client, sid, "msg-slash-held", "取消演示").status_code == 200
    deadline = time.monotonic() + 10
    while not any(row["type"] == "ASSISTANT_DELTA" for row in _events(client, sid)):
        assert time.monotonic() < deadline, "main turn never began streaming"
        time.sleep(0.05)

    manager = client.app.state.manager
    snapshot = manager.snapshot(sid)
    log = Path(chain_env["runtime_root"]) / "state" / sid / "events.jsonl"
    native_log, = (Path(chain_env["runtime_root"]) / sid / "home" / "sessions").rglob("session.v3.jsonl.zstd")
    history = log.read_bytes()
    durable_history = native_log.read_bytes()
    assert snapshot["status"] == "RUNNING" and snapshot["activeTurnId"]
    response = command(client, sid, "旁问", args="旁问隔离标记")
    assert response.status_code == 200, response.text
    assert "离线旁问" in response.json()["text"]
    assert log.read_bytes() == history
    assert native_log.read_bytes() == durable_history
    assert manager.snapshot(sid) == snapshot
    assert command(client, sid, "compact").status_code == 409
    with pytest.raises(WorkerOpError) as busy:
        client.app.state.workers[sid].call("compact", {"sessionId": sid})
    assert busy.value.op_code == "SESSION_BUSY"
    assert client.post(f"/agent/v1/sessions/{sid}/stop", json={}).status_code == 200
    assert _wait_for_terminal(client, sid)["payload"]["endReason"] == "CANCELLED"

    for idx in range(3):
        anchor = manager.snapshot(sid)["lastSequence"]
        assert _prompt(client, sid, f"msg-slash-{idx}", "关闭演示" + "复习基础概念。" * 20).status_code == 200
        assert _wait_for_terminal(client, sid, after_sequence=anchor)["payload"]["ok"]

    before = command(client, sid, "context").json()
    compacted = command(client, sid, "compact")
    assert compacted.status_code == 200, compacted.text
    result = compacted.json()
    assert result["compacted"] is True
    assert result["meta"]["summarySeq"] > 0
    assert result["meta"]["compactedItems"] >= 3
    assert command(client, sid, "context").json()["items"][0]["value"] < before["items"][0]["value"]

    anchor = manager.snapshot(sid)["lastSequence"]
    skill = command(client, sid, "学习计划", args="关闭演示：复习 Java", messageId="msg-slash-skill")
    assert skill.status_code == 200 and skill.json()["resultKind"] == "skill_turn"
    assert _wait_for_terminal(client, sid, after_sequence=anchor)["payload"]["ok"]
    assert manager.snapshot(sid)["userMessages"][-1]["content"] == "/study-plan 关闭演示：复习 Java"


def test_aside_transport_guard():
    node = shutil.which("node")
    assert node is not None, "node is required for the native guard test"
    root = Path(__file__).resolve().parent
    result = subprocess.run(
        [node, "--test", "--test-reporter=tap", "--test-name-pattern=aside", str(root / "test_official_transport.mjs")],
        capture_output=True, text=True, timeout=30,
    )
    assert result.returncode == 0 and "# pass 1" in result.stdout, result.stdout + result.stderr
