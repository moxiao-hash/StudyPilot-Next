from unittest.mock import Mock

import pytest

from app.integration.business_client import BusinessAccessError, BusinessValidationError, JavaBusinessClient


BUNDLE = {"manifest": {"slug": "sample"}, "frontendHtml": "<p>Sample</p>"}


@pytest.mark.parametrize(("name", "args", "method", "path", "body"), [
    ("plugin.inspect.list", {}, "GET", "/inspect/list", None),
    ("plugin.inspect.query", {"topic": "template:vocab-flashcards"}, "GET",
     "/inspect/query?topic=template%3Avocab-flashcards", None),
    ("plugin.verify", {**BUNDLE, "smoke": True}, "POST", "/verify", {**BUNDLE, "smoke": True}),
    ("plugin.embed.analyze", {"url": "https://example.com"}, "POST", "/analyze-embed",
     {"url": "https://example.com"}),
    ("plugin.install", BUNDLE, "POST", "/install", BUNDLE),
    ("plugin.update", {"pluginId": "p-1", **BUNDLE}, "PUT", "/p-1", BUNDLE),
    ("plugin.template.install", {"exampleCode": "pomodoro-timer"}, "POST",
     "/install-example/pomodoro-timer", None),
    ("plugin.tools.list", {}, "GET", "/agent-tools", None),
    ("plugin.tool.invoke", {"pluginSlug": "sample", "toolName": "get_stats",
                            "arguments": {"limit": 3}, "spaceId": "s-1"},
     "POST", "/agent-tools/sample/get_stats/invoke", {"arguments": {"limit": 3}, "spaceId": "s-1"}),
])
def test_plugin_rpc_dispatches_using_fixed_routes(name, args, method, path, body):
    client = JavaBusinessClient()
    result = [] if name == "plugin.tools.list" else {"ok": True}
    client._request = Mock(return_value=result)

    assert client.invoke_plugin("bound-bearer", name, args) == result
    client._request.assert_called_once_with(method, "/api/plugins" + path, "bound-bearer", body=body)


def test_plugin_rpc_rejects_approval_identity_overrides_and_invalid_paths():
    client = JavaBusinessClient()
    client._request = Mock()
    with pytest.raises(BusinessAccessError):
        client.invoke_plugin("bound-bearer", "plugin.approve", {"pluginId": "p-1"})
    for args in [{"pluginId": "../auth"}, {"pluginId": "%2Fauth"}, {"pluginId": "ok", "ownerId": "other"}]:
        with pytest.raises(BusinessValidationError):
            client.invoke_plugin("bound-bearer", "plugin.update", {**BUNDLE, **args})
    client._request.assert_not_called()


@pytest.mark.parametrize("url", [
    "http://localhost:8080", "http://127.0.0.2:8080", "http://[::1]:8080",
    "http://192.0.2.1:8081", "http://127.0.0.1:8081/api", "http://user@127.0.0.1:8081",
    "http://127.0.0.1:8081?x=y",
])
def test_java_base_url_rejects_untrusted_environment_config(monkeypatch, url):
    monkeypatch.setenv("STUDYPILOT_JAVA_BASE_URL", url)
    with pytest.raises(ValueError, match="8081"):
        JavaBusinessClient()


def test_java_base_url_reads_environment(monkeypatch):
    monkeypatch.setenv("STUDYPILOT_JAVA_BASE_URL", "http://[::1]:19081/")
    assert JavaBusinessClient().base_url == "http://[::1]:19081"


def test_plugin_update_preserves_422_diagnostics():
    from io import BytesIO
    import json
    from urllib.error import HTTPError

    report = {
        "ok": False,
        "errors": ["Invalid handler"],
        "warnings": [],
        "diagnostics": [{"code": "INVALID", "file": "backend/handler.py", "line": 8,
                         "message": "Invalid handler", "hint": "Use a declared GET route"}],
        "smoke": None,
    }
    client = JavaBusinessClient()
    client._opener.open = Mock(side_effect=HTTPError(
        "http://127.0.0.1:8081/api/plugins/p-1", 422, "Unprocessable Content", {},
        BytesIO(json.dumps(report).encode()),
    ))

    result = client.invoke_plugin("bound-bearer", "plugin.update", {"pluginId": "p-1", **BUNDLE})
    assert result == report
