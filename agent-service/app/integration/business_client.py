"""Allowlisted Java business and plugin APIs over HTTP loopback."""
from __future__ import annotations

from ipaddress import ip_address
import json
import os
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit
import urllib.request

from app.runtime.circuit_breaker import CircuitBreaker

ALLOWED_BUSINESS_TOOLS = (
    "roadmap.current.get",
    "roadmap.node.get",
    "learning.tasks.list",
    "assessment.mastery.list",
    "schedule.today.get",
    "schedule.unfinished.get",
    "settings.learning.get",
    "learning.context.get",
    "assessment.wrong_questions.summary",
)

DIRECT_CREATE_TOOLS = (
    "learning.goal.create",
    "learning.plan.create",
    "learning.plan.confirm",
    "learning.task.create",
    "roadmap.enroll",
    "assessment.node_quiz.generate",
    "assessment.node_quiz.retry",
    "assessment.task_quiz.generate",
    "assessment.wrong_question_review.create",
    "materials.text.import",
    "materials.web.import",
    "workspaces.register",
    "notifications.mark_read",
    "automation.rule.create",
)

EXTENDED_READ_TOOLS = (
    "learning.goals.list",
    "learning.plans.list",
    "learning.plan.get",
    "roadmap.stage.get",
    "roadmap.module.get",
    "assessment.wrong_questions.list",
    "assessment.node_quiz_status.get",
    "assessment.quiz.get",
    "assessment.attempt.get",
    "materials.list",
    "materials.get",
    "automation.settings.get",
    "automation.rules.list",
    "workspaces.list",
    "notifications.list",
    "navigation.resolve",
)

DIRECT_CRUD_TOOLS = ALLOWED_BUSINESS_TOOLS + EXTENDED_READ_TOOLS + DIRECT_CREATE_TOOLS

GOVERNED_UPDATE_TOOLS = (
    "learning.goal.update",
    "learning.plan.update",
    "learning.task.update",
    "roadmap.upgrade",
    "schedule.refresh",
    "materials.update",
    "settings.learning.update",
    "automation.rule.update",
    "automation.settings.update",
)

GOVERNED_DELETE_TOOLS = (
    "learning.goal.delete",
    "learning.plan.delete",
    "learning.task.delete",
    "materials.delete",
    "assessment.wrong_question.delete",
    "automation.rule.delete",
    "workspaces.delete",
)

GOVERNED_CRUD_TOOLS = GOVERNED_UPDATE_TOOLS + GOVERNED_DELETE_TOOLS

_PLUGIN_BUNDLE_FIELDS = {"manifest": dict, "schemaSql": str, "backendCode": str, "frontendHtml": str}
_PLUGIN_ROUTES = {
    "plugin.inspect.list": ("GET", "/inspect/list", {}, {}),
    "plugin.inspect.query": ("GET", "/inspect/query", {"topic": str}, {}),
    "plugin.verify": ("POST", "/verify", {"manifest": dict}, {**_PLUGIN_BUNDLE_FIELDS, "smoke": bool}),
    "plugin.embed.analyze": ("POST", "/analyze-embed", {"url": str}, {"url": str, "preferredName": str}),
    "plugin.install": ("POST", "/install", {"manifest": dict}, _PLUGIN_BUNDLE_FIELDS),
    "plugin.update": ("PUT", "/{pluginId}", {"pluginId": str, "manifest": dict}, _PLUGIN_BUNDLE_FIELDS),
    "plugin.template.install": ("POST", "/install-example/{exampleCode}", {"exampleCode": str}, {}),
    "plugin.tools.list": ("GET", "/agent-tools", {}, {}),
    "plugin.tool.invoke": ("POST", "/agent-tools/{pluginSlug}/{toolName}/invoke",
                           {"pluginSlug": str, "toolName": str}, {"arguments": dict, "spaceId": str}),
}
PLUGIN_DIRECT_TOOLS = tuple(_PLUGIN_ROUTES)

DEFAULT_JAVA_BASE_URL = "http://127.0.0.1:8081"
MAX_RESPONSE_BYTES = 2 * 1024 * 1024  # 2MB
DEFAULT_TIMEOUT_SECONDS = 15.0


class BusinessClientError(Exception):
    code = "BUSINESS_CLIENT_ERROR"

    def __init__(self, message: str, code: str | None = None) -> None:
        super().__init__(message)
        if code:
            self.code = code


class BusinessAuthError(BusinessClientError):
    code = "UNAUTHORIZED"


class BusinessAccessError(BusinessClientError):
    code = "FORBIDDEN"


class BusinessNotFoundError(BusinessClientError):
    code = "NOT_FOUND"


class BusinessValidationError(BusinessClientError):
    code = "INVALID_ARGUMENT"


class _BundleUpdateRejected(BusinessValidationError):
    def __init__(self, report: dict, message: str) -> None:
        super().__init__(message)
        self.report = report


class BusinessServerError(BusinessClientError):
    code = "UPSTREAM_FAILED"


class BusinessNetworkError(BusinessClientError):
    code = "UNAVAILABLE"


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise BusinessNetworkError("HTTP redirect is blocked")


class JavaBusinessClient:
    """Fixed-endpoint loopback client for Java Harness business bridge."""

    def __init__(self, base_url: str | None = None, _allow_test_port: bool = False) -> None:
        # Existing launchers pass _allow_test_port; every caller now uses the same loopback checks.
        configured = base_url if base_url is not None else os.environ.get(
            "STUDYPILOT_JAVA_BASE_URL", DEFAULT_JAVA_BASE_URL,
        )
        try:
            parsed = urlsplit(configured)
            host = parsed.hostname
            address = ip_address("127.0.0.1" if host == "localhost" else host)
            port = parsed.port
            authority = f"[{host}]" if address.version == 6 else host
            if (parsed.scheme != "http" or not address.is_loopback or port in (None, 0, 8080)
                    or parsed.netloc.lower() != f"{authority}:{port}" or parsed.path not in ("", "/")
                    or "?" in configured or "#" in configured
                    or any(char.isspace() or ord(char) < 32 or ord(char) == 127 for char in configured)):
                raise ValueError
        except ValueError as exc:
            raise ValueError(
                "Java business client requires an HTTP loopback URL with an explicit port other "
                f"than 8080 (default {DEFAULT_JAVA_BASE_URL})"
            ) from exc
        authority = f"[{address}]" if address.version == 6 else str(address)
        self.base_url = f"http://{authority}:{port}"

        # 禁用系统代理与重定向，确保仅直连本机目标
        self.circuit_breaker = CircuitBreaker(is_failure=lambda exc: isinstance(
            exc, (BusinessServerError, BusinessNetworkError, TimeoutError, ConnectionError),
        ))
        self._opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            _NoRedirectHandler(),
        )

    def _sanitize(self, message: str, token: str) -> str:
        if not message:
            return ""
        if token and token in message:
            message = message.replace(token, "[REDACTED]")
        return message[:500]

    def _request(
        self, method: str, path: str, token: str, body: dict | None = None,
        *, internal: bool = False,
    ) -> dict | list:
        return self.circuit_breaker.call(self._request_unprotected, method, path, token, body,
                                         internal=internal)

    def _request_unprotected(
        self, method: str, path: str, token: str, body: dict | None = None,
        *, internal: bool = False,
    ) -> dict | list:
        if not token or not isinstance(token, str):
            raise BusinessAuthError("Missing or invalid business Bearer token")

        url = f"{self.base_url}{path}"
        headers = {
            "Accept": "application/json",
        }
        if internal:
            headers["X-Internal-Service-Token"] = token
        else:
            headers["Authorization"] = f"Bearer {token}"
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode("utf-8")

        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with self._opener.open(req, timeout=DEFAULT_TIMEOUT_SECONDS) as resp:
                content = resp.read(MAX_RESPONSE_BYTES + 1)
                if len(content) > MAX_RESPONSE_BYTES:
                    raise BusinessNetworkError(f"Response exceeded maximum size of {MAX_RESPONSE_BYTES} bytes")
                text = content.decode("utf-8")
                return json.loads(text) if text else {}
        except HTTPError as err:
            content = err.read(MAX_RESPONSE_BYTES + 1)
            if len(content) > MAX_RESPONSE_BYTES:
                raise BusinessNetworkError(f"Response exceeded maximum size of {MAX_RESPONSE_BYTES} bytes") from err
            err_body = content.decode("utf-8", errors="replace")
            clean_msg = err_body or err.reason or str(err.code)
            try:
                parsed_err = json.loads(err_body)
            except ValueError:
                parsed_err = None
            if isinstance(parsed_err, dict) and "message" in parsed_err:
                clean_msg = str(parsed_err["message"])
            # 必须在 JSON 解析后再进行脱敏，防止 Unicode 转义序列在 loads 后还原出敏感 Token
            clean_msg = self._sanitize(clean_msg, token)

            if (err.code == 422 and isinstance(parsed_err, dict) and parsed_err.get("ok") is False
                    and isinstance(parsed_err.get("diagnostics"), list)
                    and token not in json.dumps(parsed_err, ensure_ascii=False)):
                raise _BundleUpdateRejected(parsed_err, clean_msg) from err
            if err.code == 401:
                raise BusinessAuthError(clean_msg or "Unauthorized") from err
            elif err.code == 403:
                raise BusinessAccessError(clean_msg or "Forbidden") from err
            elif err.code == 404:
                raise BusinessNotFoundError(clean_msg or "Not Found") from err
            elif err.code in (400, 422):
                raise BusinessValidationError(clean_msg or "Bad Request") from err
            elif 500 <= err.code < 600:
                raise BusinessServerError(clean_msg or f"Java server error {err.code}") from err
            else:
                raise BusinessClientError(f"HTTP error {err.code}: {clean_msg}") from err
        except (URLError, OSError) as err:
            clean_msg = self._sanitize(str(getattr(err, "reason", None) or err), token)
            raise BusinessNetworkError(f"Cannot connect to Java backend at {self.base_url}: {clean_msg}") from err
        except BusinessClientError:
            raise
        except Exception as err:
            clean_msg = self._sanitize(str(err), token)
            raise BusinessClientError(f"Unexpected error: {clean_msg}") from err

    def identity(self, token: str) -> dict:
        """GET /api/harness/business/identity -> {ownerId, allowedTools}"""
        res = self._request("GET", "/api/harness/business/identity", token)
        if not isinstance(res, dict) or "ownerId" not in res:
            raise BusinessServerError("Invalid identity response from Java backend")
        return res

    def current_user(self, token: str) -> dict:
        result = self._request("GET", "/api/auth/me", token)
        if not isinstance(result, dict):
            raise BusinessServerError("Invalid current user response from Java backend")
        return result

    def resolve_ai_model_config(self, owner_id: str, *, internal_token: str) -> dict:
        query = urlencode({"ownerId": owner_id})
        result = self._request(
            "GET", f"/internal/ai-models/resolve?{query}", internal_token, internal=True,
        )
        if not isinstance(result, dict) or not isinstance(result.get("configured"), bool):
            raise BusinessServerError("Invalid model configuration response from Java backend")
        return result

    def tools(self, token: str) -> list[dict]:
        """GET /api/harness/business/tools -> list of AgentToolDescriptor"""
        res = self._request("GET", "/api/harness/business/tools", token)
        if not isinstance(res, list):
            raise BusinessServerError("Invalid tools response from Java backend")

        seen = set()
        for desc in res:
            if not isinstance(desc, dict):
                raise BusinessServerError("Descriptor must be a dictionary")
            name = desc.get("name")
            effect = desc.get("effect")
            if name not in ALLOWED_BUSINESS_TOOLS:
                raise BusinessAccessError(f"Catalog contains forbidden non-whitelisted tool: {name}")
            if effect != "READ":
                raise BusinessAccessError(f"Catalog contains non-READ tool: {name} (effect={effect})")
            if name in seen:
                raise BusinessServerError(f"Duplicate tool descriptor in catalog: {name}")
            seen.add(name)

        if seen != set(ALLOWED_BUSINESS_TOOLS):
            missing = set(ALLOWED_BUSINESS_TOOLS) - seen
            raise BusinessServerError(f"Catalog is missing required read tools: {missing}")
        return res

    def invoke(self, token: str, tool_name: str, arguments: dict | None = None) -> dict:
        """POST /api/harness/business/tools/{tool_name}/invoke

        Payload strictly contains only {"arguments": arguments}.
        Rejects non-whitelisted tools locally without dispatching network calls.
        Validates real Java AgentToolInvocationResponse envelope.
        """
        if tool_name not in ALLOWED_BUSINESS_TOOLS:
            raise BusinessAccessError(
                f"Tool '{tool_name}' is not in the allowed business read tools whitelist: {ALLOWED_BUSINESS_TOOLS}"
            )
        args_payload = arguments if arguments is not None else {}
        if not isinstance(args_payload, dict):
            raise BusinessValidationError("Tool arguments must be a dictionary")

        body = {"arguments": args_payload}
        res = self._request("POST", f"/api/harness/business/tools/{tool_name}/invoke", token, body=body)
        if not isinstance(res, dict):
            raise BusinessServerError("Invalid tool invocation envelope: response must be a JSON object")

        # 拒绝虚构的 status/result 伪成功信封
        if "status" in res or "result" in res:
            raise BusinessServerError("Invalid tool invocation envelope: fabricated status/result not allowed")

        # 真实 Java 合同 (AgentToolInvocationResponse):
        # toolName (string), toolVersion (int), data (any), truncated (bool), action (string or None)
        if res.get("toolName") != tool_name:
            raise BusinessServerError(
                f"Tool name mismatch in Java response: expected {tool_name}, got {res.get('toolName')}"
            )

        if not isinstance(res.get("toolVersion"), int):
            raise BusinessServerError("Invalid tool invocation envelope: missing or non-integer toolVersion")

        if "data" not in res:
            raise BusinessServerError("Invalid tool invocation envelope: missing 'data' field")

        if not isinstance(res.get("truncated"), bool):
            raise BusinessServerError("Invalid tool invocation envelope: missing or non-boolean 'truncated' field")

        action = res.get("action")
        if action is not None and not isinstance(action, str):
            raise BusinessServerError("Invalid tool invocation envelope: 'action' must be string or None")

        return res

    def invoke_plugin(self, token: str, tool_name: str, arguments: dict | None = None) -> dict | list:
        if tool_name not in PLUGIN_DIRECT_TOOLS:
            raise BusinessAccessError("Tool is not in the plugin tool whitelist")
        method, route, required, payload_fields = _PLUGIN_ROUTES[tool_name]
        args = arguments if arguments is not None else {}
        if not isinstance(args, dict) or args.keys() - (required.keys() | payload_fields.keys()):
            raise BusinessValidationError("Unexpected plugin tool arguments")
        for key, expected in (required | payload_fields).items():
            if key in args and not isinstance(args[key], expected):
                raise BusinessValidationError(f"Invalid plugin argument: {key}")
            if key in required and (key not in args or (expected is str and not args[key].strip())):
                raise BusinessValidationError(f"Missing plugin argument: {key}")

        segments = {}
        for segment in route.split("/"):
            if not segment.startswith("{"):
                continue
            key = segment[1:-1]
            value = args[key]
            if value in (".", "..") or any(char in value for char in "/\\%;") or any(
                ord(char) < 32 or ord(char) == 127 for char in value
            ):
                raise BusinessValidationError(f"Invalid plugin path segment: {key}")
            segments[key] = quote(value, safe="")
        path = "/api/plugins" + route.format(**segments)
        if tool_name == "plugin.inspect.query":
            path += "?" + urlencode({"topic": args["topic"]})
        body = {key: args[key] for key in payload_fields if key in args} if payload_fields else None
        try:
            return self._request(method, path, token, body=body)
        except _BundleUpdateRejected as exc:
            if tool_name != "plugin.update":
                raise
            return exc.report

    def invoke_crud_direct(self, token: str, tool_name: str, arguments: dict | None = None) -> dict:
        """POST /api/harness/business/crud/tools/{tool_name}/invoke

        Executes any direct READ, NAVIGATE, or CREATE tool without user confirmation.
        Falls back to existing Java REST/internal endpoints if the running JVM pre-dates
        HarnessCrudBridgeController so live in-memory H2 sessions never need a destructive restart.
        """
        if tool_name not in DIRECT_CRUD_TOOLS:
            raise BusinessAccessError(f"Tool '{tool_name}' is not in the direct CRUD tools whitelist")
        args_payload = arguments if arguments is not None else {}
        if not isinstance(args_payload, dict):
            raise BusinessValidationError("Tool arguments must be a dictionary")

        body = {"arguments": args_payload}
        try:
            res = self._request("POST", f"/api/harness/business/crud/tools/{tool_name}/invoke", token, body=body)
            if isinstance(res, dict) and res.get("toolName") == tool_name and "data" in res:
                return res
        except BusinessNotFoundError:
            pass

        return self._invoke_direct_fallback(token, tool_name, args_payload)

    def _request_internal(self, method: str, path: str, body: dict | None = None) -> dict | list:
        import os

        internal_token = os.environ.get("INTERNAL_SERVICE_TOKEN", "test-internal-token").strip() or "test-internal-token"
        url = f"{self.base_url}{path}"
        headers = {
            "X-Internal-Service-Token": internal_token,
            "Accept": "application/json",
        }
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode("utf-8")
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with self._opener.open(req, timeout=DEFAULT_TIMEOUT_SECONDS) as resp:
                raw = resp.read(MAX_RESPONSE_BYTES + 1).decode("utf-8")
                return json.loads(raw) if raw else {}
        except HTTPError as err:
            err_body = err.read(MAX_RESPONSE_BYTES + 1).decode("utf-8", errors="replace")
            clean_msg = err_body or err.reason or str(err.code)
            try:
                parsed = json.loads(err_body)
                if isinstance(parsed, dict) and "message" in parsed:
                    clean_msg = str(parsed["message"])
            except Exception:
                pass
            if err.code == 404:
                raise BusinessNotFoundError(clean_msg) from err
            if err.code == 400:
                raise BusinessValidationError(clean_msg) from err
            raise BusinessServerError(clean_msg) from err

    def _invoke_direct_fallback(self, token: str, tool_name: str, args: dict) -> dict:
        from datetime import date, timedelta

        if tool_name in ALLOWED_BUSINESS_TOOLS:
            return self.invoke(token, tool_name, args)

        if tool_name in EXTENDED_READ_TOOLS:
            ident = self.identity(token)
            owner_id = str(ident["ownerId"])
            res = self._request_internal(
                "POST",
                f"/internal/agent-tools/{tool_name}/invoke",
                {"ownerId": owner_id, "arguments": args},
            )
            if isinstance(res, dict) and "data" in res:
                return {
                    "toolName": tool_name,
                    "toolVersion": int(res.get("toolVersion", 1)),
                    "data": res.get("data"),
                    "truncated": bool(res.get("truncated", False)),
                    "action": None,
                }
            raise BusinessServerError(f"Unexpected internal read response for {tool_name}")

        # Direct CREATE tools via live user Bearer REST endpoints
        today = date.today()
        if tool_name == "learning.goal.create":
            title = str(args.get("title") or "").strip()
            if not title:
                raise BusinessValidationError("缺少目标名称 title")
            target_date = str(args.get("targetDate") or (today + timedelta(days=30)).isoformat())
            if target_date <= today.isoformat():
                target_date = (today + timedelta(days=7)).isoformat()
            hours = max(1, min(40, int(args.get("weeklyStudyHours") or 8)))
            data = self._request(
                "POST",
                "/api/learning-goals",
                token,
                {"title": title, "targetDate": target_date, "weeklyStudyHours": hours},
            )
        elif tool_name == "learning.plan.create":
            title = str(args.get("title") or "").strip()
            if not title:
                raise BusinessValidationError("缺少计划名称 title")
            goal_id = str(args.get("goalId") or "").strip()
            if not goal_id:
                goals = self._request("GET", "/api/learning-goals", token)
                if isinstance(goals, list) and goals:
                    goal_id = str(goals[0]["id"])
                else:
                    created_goal = self._request(
                        "POST",
                        "/api/learning-goals",
                        token,
                        {
                            "title": f"{title}关联目标",
                            "targetDate": (today + timedelta(days=30)).isoformat(),
                            "weeklyStudyHours": 8,
                        },
                    )
                    goal_id = str(created_goal["id"])
            start_date = str(args.get("startDate") or today.isoformat())
            end_date = str(args.get("endDate") or (today + timedelta(days=14)).isoformat())
            plan = self._request(
                "POST",
                "/api/learning-plans",
                token,
                {"goalId": goal_id, "title": title, "startDate": start_date, "endDate": end_date},
            )
            if isinstance(plan, dict) and plan.get("status") == "DRAFT":
                plan = self._request("POST", f"/api/learning-plans/{plan['id']}/confirm", token, {})
            data = plan
        elif tool_name == "learning.plan.confirm":
            plan_id = str(args.get("planId") or "").strip()
            data = self._request("POST", f"/api/learning-plans/{plan_id}/confirm", token, {})
        elif tool_name == "learning.task.create":
            title = str(args.get("title") or "").strip()
            if not title:
                raise BusinessValidationError("缺少任务名称 title")
            plan_id = str(args.get("planId") or "").strip()
            if not plan_id:
                plans = self._request("GET", "/api/learning-plans", token)
                confirmed = [p for p in (plans if isinstance(plans, list) else []) if p.get("status") == "CONFIRMED"]
                if confirmed:
                    plan_id = str(confirmed[0]["id"])
                elif isinstance(plans, list) and plans:
                    conf = self._request("POST", f"/api/learning-plans/{plans[0]['id']}/confirm", token, {})
                    plan_id = str(conf["id"])
                else:
                    created_plan = self._invoke_direct_fallback(
                        token, "learning.plan.create", {"title": "默认学习计划"}
                    )["data"]
                    plan_id = str(created_plan["id"])
            sched = str(args.get("scheduledDate") or today.isoformat())
            est = max(5, min(480, int(args.get("estimatedMinutes") or 30)))
            data = self._request(
                "POST",
                f"/api/learning-plans/{plan_id}/tasks",
                token,
                {"title": title, "scheduledDate": sched, "estimatedMinutes": est},
            )
        elif tool_name == "roadmap.enroll":
            code = str(args.get("roadmapCode") or "studypilot-java-ai")
            ver = int(args.get("templateVersion") or 2)
            data = self._request(
                "POST",
                "/api/roadmap-enrollments",
                token,
                {"roadmapCode": code, "templateVersion": ver},
            )
        elif tool_name in ("assessment.node_quiz.generate", "assessment.node_quiz.retry"):
            import uuid

            node_id = str(args.get("nodeId") or "").strip()
            data = self._request(
                "POST",
                f"/api/roadmaps/current/nodes/{node_id}/quiz/retry",
                token,
                {"idempotencyKey": f"m5-node-quiz:{uuid.uuid4()}"},
            )
        elif tool_name == "assessment.task_quiz.generate":
            task_id = str(args.get("taskId") or "").strip()
            data = self._request(
                "POST",
                "/api/assistant/quizzes/generate",
                token,
                {"taskId": task_id, "webSearch": str(args.get("webSearch") or "DISABLED")},
            )
        elif tool_name == "assessment.wrong_question_review.create":
            import uuid

            payload: dict = {"idempotencyKey": f"m5-wq-review:{uuid.uuid4()}"}
            if args.get("chapterKey"):
                payload["chapterKey"] = str(args["chapterKey"])
            data = self._request("POST", "/api/wrong-question-reviews", token, payload)
        elif tool_name == "materials.text.import":
            data = self._request(
                "POST",
                "/api/materials/text",
                token,
                {
                    "title": str(args.get("title") or "").strip(),
                    "content": str(args.get("content") or ""),
                    "category": str(args.get("category") or "LEARNING_MATERIAL"),
                    "privacyLevel": str(args.get("privacyLevel") or "NORMAL"),
                },
            )
        elif tool_name == "materials.web.import":
            data = self._request(
                "POST",
                "/api/materials/web",
                token,
                {
                    "title": str(args.get("title") or "").strip(),
                    "url": str(args.get("sourceUrl") or args.get("url") or "").strip(),
                    "category": str(args.get("category") or "LEARNING_MATERIAL"),
                    "privacyLevel": str(args.get("privacyLevel") or "NORMAL"),
                },
            )
        elif tool_name == "workspaces.register":
            data = self._request(
                "POST",
                "/api/workspaces",
                token,
                {"name": str(args.get("name") or "").strip(), "rootPath": str(args.get("rootPath") or "").strip()},
            )
        elif tool_name == "notifications.mark_read":
            nid = str(args.get("notificationId") or "").strip()
            if nid.upper() == "ALL":
                items = self._request("GET", "/api/notifications", token)
                marked = []
                for item in (items if isinstance(items, list) else []):
                    if isinstance(item, dict) and item.get("id"):
                        marked.append(self._request("POST", f"/api/notifications/{item['id']}/read", token, {}))
                data = {"markedCount": len(marked), "items": marked}
            else:
                data = self._request("POST", f"/api/notifications/{nid}/read", token, {})
        elif tool_name == "automation.rule.create":
            data = self._request(
                "POST",
                "/api/assistant-automation/rules",
                token,
                {
                    "type": str(args.get("type") or "WEAKNESS_REVIEW_REMINDER"),
                    "timezone": str(args.get("timezone") or "Asia/Shanghai"),
                    "localTime": str(args.get("localTime") or "20:00"),
                    "enabled": bool(args.get("enabled", True)),
                },
            )
        else:
            raise BusinessAccessError(f"Unsupported direct CRUD tool: {tool_name}")

        return {
            "toolName": tool_name,
            "toolVersion": 1,
            "data": data,
            "truncated": False,
            "action": None,
        }
