import json
import shutil
import sqlite3
import subprocess
import sys
from pathlib import Path

import pytest

from plugin_runtime.executor import invoke
from plugin_runtime.validator import verify

EXAMPLE = Path(__file__).resolve().parents[1] / "examples" / "vocab-flashcards"


@pytest.fixture
def bundle(tmp_path):
    return Path(shutil.copytree(EXAMPLE, tmp_path / "bundle"))


def request(method="GET", path="/cards", body=None):
    return {"method": method, "path": path, "query": {}, "body": body, "userId": "owner",
                "pluginId": "plugin", "spaceId": None}


def cli(command, bundle, data=None, *options):
    result = subprocess.run(
        [sys.executable, "-m", "plugin_runtime.cli", command, "--bundle-dir", str(bundle), *options],
        input=json.dumps(data), capture_output=True, text=True, check=False,
    )
    return result.returncode, json.loads(result.stdout)


def test_verify_bundled_example(bundle):
    result = verify(bundle)
    assert result["ok"] and not result["errors"]
    assert result["manifest"]["slug"] == "vocab-flashcards"
    assert not (bundle / "storage").exists()


@pytest.mark.parametrize(("file", "contents"), [
    ("manifest.json", "[]"),
    ("schema.sql", "ATTACH DATABASE 'other.sqlite3' AS foreign_db;"),
    ("schema.sql", "DETACH DATABASE foreign_db;"),
    ("schema.sql", "PRAGMA foreign_keys = 0;"),
    ("schema.sql", "SELECT load_extension('missing');"),
    ("schema.sql", "CREATE TABLE broken(;"),
    ("backend/handler.py", "def handle(db, request): return {}"),
    ("backend/handler.py", "import os\ndef handle(request, db): return {}"),
    ("backend/handler.py", "def handle(request, db): return open('notes.txt')"),
    ("backend/handler.py", "def handle(request, db): return db.__class__"),
    ("frontend/index.html", "a" * (256 * 1024 + 1)),
])
def test_verify_rejects_invalid_bundle(bundle, file, contents):
    (bundle / file).write_text(contents, encoding="utf-8")
    result = verify(bundle)
    assert not result["ok"]
    assert any(file in error for error in result["errors"])


@pytest.mark.parametrize(("url", "valid"), [
    ("https://example.com/dashboard", True),
    ("http://example.com", False),
    ("https://", False),
    ("https://user@example.com", False),
    ("https://localhost/dashboard", False),
    ("https://192.168.0.10/dashboard", False),
    ("https://[::1]/dashboard", False),
])
def test_embed_manifest(tmp_path, url, valid):
    manifest = {
        "schemaVersion": "1.0", "slug": "external", "name": "External", "version": "1.0.0",
        "description": "Dashboard", "icon": "🧩", "pluginType": "EXTERNAL_EMBED",
        "frontend": {"mode": "EXTERNAL_EMBED", "externalUrl": url},
        "permissions": {"storage": "none", "network": "embed-only"},
    }
    (tmp_path / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
    assert verify(tmp_path)["ok"] is valid


def replace_handler(bundle, body):
    (bundle / "backend" / "handler.py").write_text(
        f"def handle(request, db):\n{body}\n", encoding="utf-8",
    )


def test_executor_times_out(bundle):
    replace_handler(bundle, "    while True: pass")
    assert invoke(bundle, request(), timeout=0.5)["status"] == 504


def test_executor_caps_child_output(bundle):
    replace_handler(bundle, "    return {'status': 200, 'body': 'x' * (513 * 1024)}")
    assert invoke(bundle, request())["status"] == 502


def test_executor_uses_isolated_storage_and_filtered_environment(bundle, tmp_path, monkeypatch):
    monkeypatch.setenv("TEST_HOST_SECRET", "secret-sentinel")
    monkeypatch.setenv("PYTHONPATH", str(tmp_path))
    (tmp_path / "sitecustomize.py").write_text("print('unexpected host startup hook')")
    started_environments = []
    popen = subprocess.Popen

    def capture_env(*args, **kwargs):
        started_environments.append(kwargs["env"])
        return popen(*args, **kwargs)

    monkeypatch.setattr(subprocess, "Popen", capture_env)
    other = Path(shutil.copytree(EXAMPLE, tmp_path / "other"))
    assert invoke(bundle, request("POST", "/cards", {"word": "pilot", "meaning": "飞行员"}))[
        "status"
    ] == 201
    assert invoke(other, request())["body"] == {"cards": []}
    assert invoke(bundle, request())["body"]["cards"][0]["word"] == "pilot"
    assert (bundle / "storage" / "plugin.sqlite3").is_file()
    assert set(started_environments[0]) == {
        "PATH", "PYTHONNOUSERSITE", "PYTHONDONTWRITEBYTECODE", "PYTHONUTF8", "PYTHONPATH",
        "STUDYPILOT_PLUGIN_ID", "STUDYPILOT_PLUGIN_DIR",
    }
    assert started_environments[0]["PYTHONPATH"] != str(tmp_path)
    assert started_environments[0]["STUDYPILOT_PLUGIN_DIR"] == str(bundle.resolve())


def test_cli_and_flashcards_lifecycle(bundle):
    code, verified = cli("verify", bundle)
    assert code == 0 and verified["ok"]
    assert cli("init", bundle)[1]["status"] == 200
    assert cli("init", bundle)[1]["status"] == 200
    code, created = cli("invoke", bundle, request("POST", "/cards", {
        "word": "pilot", "meaning": "飞行员",
    }))
    assert code == 0 and created["status"] == 201
    card_id = created["body"]["id"]
    for days in (1, 2, 4, 7, 15, 15):
        _, reviewed = cli("invoke", bundle, request("POST", "/cards/review", {"id": card_id}))
        assert reviewed["status"] == 200
        assert reviewed["body"]["intervalDays"] == days
    assert cli("invoke", bundle, request("GET", "/stats"))[1]["body"] == {
        "total": 1, "due": 0, "reviewed": 1,
    }
    assert cli("invoke", bundle, request("DELETE", "/cards/delete", {"id": card_id}))[
        1
    ]["status"] == 200
    assert cli("invoke", bundle, request())[1]["body"] == {"cards": []}


def test_failed_handler_rolls_back(bundle):
    cli("init", bundle)
    replace_handler(bundle, "    db.execute(\"INSERT INTO cards (word, meaning) VALUES ('x','y')\")\n"
                    "    raise ValueError('failure')")
    assert invoke(bundle, request())["status"] == 500
    with sqlite3.connect(bundle / "storage" / "plugin.sqlite3") as connection:
        assert connection.execute("SELECT COUNT(*) FROM cards").fetchone() == (0,)


def test_schema_seed_is_initialized_only_once(bundle):
    schema = bundle / "schema.sql"
    schema.write_text(schema.read_text() + "\nINSERT INTO cards (word, meaning) VALUES ('initial', '初始');")
    assert cli("verify", bundle)[0] == 0
    assert cli("init", bundle)[0] == 0
    assert cli("init", bundle)[0] == 0
    cards = invoke(bundle, request())["body"]["cards"]
    assert [card["word"] for card in cards] == ["initial"]


def test_executor_denies_forbidden_sql_during_invocation(bundle):
    replace_handler(bundle, "    db.execute('PRAGMA user_version = 0')\n"
                    "    return {'status': 200, 'body': None}")
    assert invoke(bundle, request())["status"] == 500
    with sqlite3.connect(bundle / "storage" / "plugin.sqlite3") as connection:
        assert connection.execute("PRAGMA user_version").fetchone() == (1,)


def test_cli_rejected_bundle_and_bad_stdin(bundle):
    (bundle / "manifest.json").write_text('{"schemaVersion":"1.0","schemaVersion":"1.0"}')
    code, result = cli("verify", bundle)
    assert code == 1 and result["manifest"] is None
    assert "Duplicate JSON key" in result["errors"][0]
    result = subprocess.run(
        [sys.executable, "-m", "plugin_runtime.cli", "invoke", "--bundle-dir", str(bundle)],
        input="{", capture_output=True, text=True, check=False,
    )
    assert result.returncode == 1
    assert json.loads(result.stdout)["status"] == 400


def test_manifest_defaults_and_frontend_entry_containment(bundle):
    path = bundle / "manifest.json"
    manifest = json.loads(path.read_text())
    manifest.pop("icon")
    manifest["frontend"].pop("entry")
    path.write_text(json.dumps(manifest))
    result = verify(bundle)
    assert result["ok"]
    assert result["manifest"]["icon"] == "🧩"
    assert result["manifest"]["frontend"]["entry"] == "frontend/index.html"

    manifest["frontend"]["entry"] = "frontend/../outside.html"
    path.write_text(json.dumps(manifest))
    result = verify(bundle)
    assert not result["ok"]
    assert "frontend.entry" in result["errors"][0]


@pytest.mark.parametrize(("file", "contents", "line", "message", "hint"), [
    ("backend/handler.py", "\nimport os\ndef handle(request, db): pass\n",
     2, "Prohibited import", "datetime"),
    ("backend/handler.py", "def handle(request, db):\n    return open('notes')\n",
     2, "Prohibited name", "db.query"),
    ("backend/handler.py", "def handle(request, db):\n    return db.unknown\n",
     2, "Prohibited attribute", "db.query"),
    ("backend/handler.py", "def handle(request, db):\n    return )\n",
     2, "unmatched", "def handle"),
    ("schema.sql", "CREATE TABLE sample (id INTEGER);\n-- comment\nPRAGMA user_version;\n",
     3, "Prohibited SQL keyword", "CREATE TABLE"),
    ("schema.sql", "CREATE TABLE sample (id INTEGER);\n-- comment\nDROP TABLE sample;\n",
     3, "not authorized", "CREATE TABLE"),
    ("schema.sql", "CREATE TABLE sample (id INTEGER);\nCREATE TABLE other (\n    SELECT\n);",
     3, 'near "SELECT"', "CREATE TABLE"),
    ("schema.sql", "CREATE TABLE sample (id INTEGER)\n\x00;",
     2, "null character", "CREATE TABLE"),
    ("schema.sql", "SELECT\n    readfile('other.sqlite3');",
     2, "readfile", "CREATE TABLE"),
    ("manifest.json", '{\n  "value": 1e999\n}',
     2, "Invalid JSON constant", "finite numbers"),
    ("manifest.json", '{\n  "slug": "one",\n  "slug": "two"\n}',
     3, "Duplicate JSON key", "one value"),
    ("manifest.json", '{\n  "slug":\n}',
     3, "Expecting value", "JSON"),
])
def test_verify_teaching_diagnostic(bundle, file, contents, line, message, hint):
    (bundle / file).write_text(contents)
    code, result = cli("verify", bundle)
    assert code == 1 and not result["ok"]
    assert result["warnings"] == [] and result["smoke"] is None
    diagnostic, = result["diagnostics"]
    assert set(diagnostic) == {"code", "file", "line", "message", "hint"}
    assert diagnostic["code"] and diagnostic["file"] == file and diagnostic["line"] == line
    assert message in diagnostic["message"] and hint in diagnostic["hint"]
    assert result["errors"] == [f"{file}: {diagnostic['message']}"]


def test_verify_points_to_invalid_route_in_nested_manifest(bundle):
    path = bundle / "manifest.json"
    manifest = path.read_text().replace('"path": "/stats"', '"path": "/../stats"')
    path.write_text(manifest)
    diagnostic, = verify(bundle)["diagnostics"]
    assert diagnostic["line"] == next(
        line for line, text in enumerate(manifest.splitlines(), 1) if '"/../stats"' in text
    )
    assert "/items" in diagnostic["hint"]


def test_verify_points_to_external_url(bundle):
    (bundle / "manifest.json").write_text(
        '{ "schemaVersion": "1.0", "slug": "external", "name": "External",\n'
        '  "version": "1.0.0", "description": "Dashboard", "pluginType": "EXTERNAL_EMBED",\n'
        '  "frontend": {"mode": "EXTERNAL_EMBED",\n'
        '    "externalUrl": "http://example.com/dashboard"},\n'
        '  "permissions": {"storage": "none", "network": "embed-only"} }'
    )
    diagnostic, = verify(bundle)["diagnostics"]
    assert diagnostic["line"] == 4
    assert "https://example.com" in diagnostic["hint"]


def test_smoke_uses_first_get_and_fresh_disposable_storage(bundle):
    assert cli("init", bundle)[0] == 0
    assert invoke(bundle, request("POST", "/cards", {"word": "saved", "meaning": "保留"}))[
        "status"
    ] == 201
    database = bundle / "storage" / "plugin.sqlite3"
    original = database.read_bytes()
    manifest_path = bundle / "manifest.json"
    manifest = json.loads(manifest_path.read_text())
    routes = manifest["backend"]["routes"]
    routes[0], routes[1] = routes[1], routes[0]
    manifest_path.write_text(json.dumps(manifest))
    replace_handler(bundle, """    if request["path"] != "/cards":
        return {"status": 404}
    if db.query_one("SELECT COUNT(*) AS total FROM cards")["total"] != 0:
        return {"status": 409}
    db.execute("INSERT INTO cards (word, meaning) VALUES (?, ?)", ("smoke", "临时"))
    return {"status": 200}""")

    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 0 and result["ok"]
    assert result["smoke"] == {
        "ran": True, "ok": True, "route": "/cards", "status": 200, "error": None,
    }
    assert database.read_bytes() == original
    assert list(database.parent.iterdir()) == [database]


def test_smoke_reports_route_failure_without_creating_storage(bundle):
    replace_handler(bundle, "    return {'status': 422, 'body': {'error': 'missing input'}}")
    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 1 and not result["ok"]
    assert result["smoke"] == {
        "ran": True, "ok": False, "route": "/cards", "status": 422, "error": "missing input",
    }
    assert not (bundle / "storage").exists()


def test_smoke_skips_bundles_without_get_and_invalid_bundles(bundle):
    manifest_path = bundle / "manifest.json"
    manifest = json.loads(manifest_path.read_text())
    manifest["backend"]["routes"] = [
        route for route in manifest["backend"]["routes"] if route["method"] != "GET"
    ]
    manifest_path.write_text(json.dumps(manifest))
    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 0
    assert result["smoke"] == {
        "ran": False, "ok": True, "route": None, "status": None, "error": None,
    }
    manifest_path.write_text("[]")
    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 1
    assert result["smoke"]["ran"] is False and result["smoke"]["ok"] is False
    assert not (bundle / "storage").exists()


def test_pomodoro_lifecycle(tmp_path):
    bundle = Path(shutil.copytree(EXAMPLE.with_name("pomodoro-timer"), tmp_path / "pomodoro"))
    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 0 and result["smoke"]["route"] == "/sessions"
    assert not (bundle / "storage").exists()
    tools = {tool["name"]: tool["route"] for tool in result["manifest"]["agentTools"]}
    assert tools == {
        "pomodoro_log_session": {"method": "POST", "path": "/sessions"},
        "pomodoro_get_stats": {"method": "GET", "path": "/stats"},
    }

    assert cli("init", bundle)[1]["status"] == 200
    assert invoke(bundle, request("GET", "/sessions"))["body"] == {"sessions": []}
    assert invoke(bundle, request("POST", "/sessions", {
        "topic": "数学", "durationMinutes": True,
    }))["status"] == 400
    session = invoke(bundle, request("POST", "/sessions", {
        "topic": "数学", "durationMinutes": 25, "note": "复习",
    }))
    assert session["status"] == 201
    created = session["body"]
    assert (created["topic"], created["durationMinutes"], created["note"]) == ("数学", 25, "复习")
    assert created["completedAt"]
    assert invoke(bundle, request("GET", "/sessions"))["body"] == {"sessions": [created]}
    assert invoke(bundle, request("GET", "/stats"))["body"] == {"totalSessions": 1, "totalMinutes": 25}
    assert invoke(bundle, request("DELETE", "/sessions/delete", {"id": created["id"]}))["status"] == 200
    assert invoke(bundle, request("DELETE", "/sessions/delete", {"id": created["id"]}))["status"] == 404
    assert invoke(bundle, request("GET", "/stats"))["body"] == {"totalSessions": 0, "totalMinutes": 0}


def test_smoke_teaches_handler_sql_errors(bundle):
    replace_handler(bundle, """    db.execute('PRAGMA user_version')
    return {'status': 200}""")
    code, result = cli("verify", bundle, None, "--smoke")
    assert code == 1
    assert result["smoke"]["status"] == 500
    diagnostic, = result["diagnostics"]
    assert diagnostic["code"] == "sql.forbidden"
    assert diagnostic["file"] == "backend/handler.py" and diagnostic["line"] == 2
    assert "db.query" in diagnostic["hint"]
    assert not (bundle / "storage").exists()
