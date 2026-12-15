import ast
import ipaddress
import json
import math
import re
import sqlite3
from pathlib import Path
from urllib.parse import urlsplit

METHODS = frozenset({"GET", "POST", "PUT", "PATCH", "DELETE"})
FRONTEND_LIMIT = 256 * 1024
CONFIG_LIMIT = 512 * 1024
SLUG = r"[a-z0-9][a-z0-9-]{1,47}"
NUMBER = r"(?:0|[1-9][0-9]*)"
PRERELEASE = rf"(?:{NUMBER}|[0-9]*[A-Za-z-][0-9A-Za-z-]*)"
SEMVER = (
    rf"{NUMBER}\.{NUMBER}\.{NUMBER}(?:-{PRERELEASE}(?:\.{PRERELEASE})*)?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"
)
HTML_ENTRY = r"frontend/(?:[A-Za-z0-9_][A-Za-z0-9_.-]*/)*[A-Za-z0-9_][A-Za-z0-9_.-]*\.html"
ROUTE_PATH = r"/(?:[A-Za-z0-9_.~-]+(?:/[A-Za-z0-9_.~-]+)*)?"
SAFE_IMPORTS = {
    "datetime": ("date", "datetime", "time", "timedelta", "timezone", "UTC"),
    "math": ("ceil", "floor", "sqrt", "log", "isfinite", "pi", "e"),
}
SAFE_ATTRIBUTES = frozenset({
    "query", "query_one", "execute",
    "get", "keys", "values", "items", "setdefault", "update", "pop", "popitem", "copy",
    "append", "extend", "remove", "insert", "sort", "reverse", "count", "index", "clear",
    "strip", "lstrip", "rstrip", "split", "rsplit", "splitlines", "join", "replace",
    "lower", "upper", "casefold", "capitalize", "title", "startswith", "endswith",
    "find", "removeprefix", "removesuffix", "isdigit", "isalpha", "isalnum", "isspace",
    "encode", "decode", "hex", "fromhex",
    "add", "discard", "difference", "intersection", "union", "issubset", "issuperset",
    "now", "today", "fromisoformat", "isoformat", "strftime", "strptime", "date", "time",
    "year", "month", "day", "hour", "minute", "second", "days", "seconds", "total_seconds",
    "timestamp", "fromtimestamp", "astimezone", "weekday", "utc", "combine",
    *(name for exports in SAFE_IMPORTS.values() for name in exports),
})
FORBIDDEN_NAMES = frozenset({
    "eval", "exec", "compile", "__import__", "open", "input", "globals", "locals",
    "vars", "getattr", "setattr", "delattr", "breakpoint", "help", "dir",
    "type", "object", "super", "memoryview",
})
SQL_TOKENS = re.compile(r"""--[^\n]*|/\*[\s\S]*?\*/|'(?:''|[^'])*'|[A-Za-z_][A-Za-z_0-9]*""")
SQL_COMMENT = r"--[^\n]*|/\*[\s\S]*?\*/"
FORBIDDEN_SQL = frozenset({"ATTACH", "DETACH", "PRAGMA", "LOAD_EXTENSION"})
DATA_ACTIONS = frozenset({
    sqlite3.SQLITE_SELECT, sqlite3.SQLITE_READ, sqlite3.SQLITE_INSERT,
    sqlite3.SQLITE_UPDATE, sqlite3.SQLITE_DELETE, sqlite3.SQLITE_RECURSIVE, sqlite3.SQLITE_FUNCTION,
})
SCHEMA_ACTIONS = DATA_ACTIONS | {
    sqlite3.SQLITE_CREATE_TABLE, sqlite3.SQLITE_CREATE_INDEX, sqlite3.SQLITE_CREATE_VIEW,
    sqlite3.SQLITE_CREATE_TRIGGER, sqlite3.SQLITE_REINDEX,
}


class ValidationError(ValueError):
    def __init__(self, message, *, code=None, line=None, hint=None, path=()):
        super().__init__(message)
        self.code = code
        self.line = line
        self.hint = hint
        self.path = path


def strict_json(data):
    def invalid_constant(value):
        raise ValidationError(f"Invalid JSON constant: {value}")

    def finite_float(value):
        number = float(value)
        return number if math.isfinite(number) else invalid_constant(value)

    def unique_object(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, f"Duplicate JSON key: {key}")
            result[key] = value
        return result

    if isinstance(data, (bytes, bytearray)):
        data = data.decode("utf-8")
    return json.loads(
        data, parse_constant=invalid_constant, parse_float=finite_float,
        object_pairs_hook=unique_object,
    )


def require(condition, message):
    if not condition:
        raise ValidationError(message)


def safe_https(url):
    if not isinstance(url, str) or not url.startswith("https://"):
        return False
    if re.search(r"[\s\\\x00-\x1f\x7f]", url):
        return False
    try:
        parsed = urlsplit(url)
        if not parsed.hostname or parsed.username is not None or parsed.port == 0:
            return False
        host = parsed.hostname.rstrip(".").lower()
        if not host or host == "localhost" or host.endswith(".localhost"):
            return False
        try:
            address = ipaddress.ip_address(host)
        except ValueError:
            return True
        return address.is_global and not address.is_multicast
    except ValueError:
        return False


def route_path(path):
    return (
        isinstance(path, str) and re.fullmatch(ROUTE_PATH, path) is not None
        and not any(segment in {".", ".."} for segment in path.split("/"))
    )


def require_field(condition, message, path, hint, *, code="manifest.invalid"):
    if not condition:
        raise ValidationError(message, code=code, path=path, hint=hint)


def check_object(value, required, optional, path=()):
    label = ".".join("[]" if isinstance(part, int) else part for part in path) or "manifest"
    require_field(isinstance(value, dict), f"{label} must be an object", path,
                  "Use a JSON object with named fields inside braces.")
    missing = sorted(set(required) - value.keys())
    unknown = sorted(value.keys() - set(required) - set(optional))
    require_field(not missing, f"{label} missing fields: {', '.join(missing)}", path,
                  f"Add the required fields to this JSON object: {', '.join(missing)}.")
    if unknown:
        require_field(False, f"{label} unknown fields: {', '.join(unknown)}", (*path, unknown[0]),
                      f"Remove these fields or use the Plugin Bundle v1 names: {', '.join(unknown)}.")


def check_string(value, name, maximum, hint, pattern=None):
    valid = isinstance(value, str) and 1 <= len(value) <= maximum
    require_field(valid and (pattern is None or re.fullmatch(pattern, value)),
                  f"Invalid {name}", (name,), hint)


def check_route(route, path, summary=False):
    required = ("method", "path", "summary") if summary else ("method", "path")
    check_object(route, required, (), path)
    label = "backend.routes[]" if summary else "agentTools[].route"
    require_field(isinstance(route["method"], str) and route["method"] in METHODS,
                  f"Invalid {label}.method", (*path, "method"),
                  "Use GET, POST, PUT, PATCH or DELETE in uppercase.")
    require_field(route_path(route["path"]), f"Invalid {label}.path", (*path, "path"),
                  "Use a plugin route such as /items without queries, fragments or dot segments.")
    if summary:
        require_field(isinstance(route["summary"], str) and bool(route["summary"]),
                      f"Invalid {label}.summary", (*path, "summary"),
                      "Describe what this route does in a nonempty summary.")
    return route["method"], route["path"]


def check_permissions(permissions, storage, network, plugin_type):
    for key, expected in (("storage", storage), ("network", network)):
        require_field(permissions[key] == expected, f"{plugin_type} requires {storage} and {network}",
                      ("permissions", key), f'Set permissions.{key} to "{expected}".')


def validate_manifest(manifest):
    check_object(
        manifest,
        ("schemaVersion", "slug", "name", "version", "description", "pluginType",
         "frontend", "permissions"),
        ("icon", "backend", "agentTools"),
    )
    require_field(manifest["schemaVersion"] == "1.0", "schemaVersion must be 1.0",
                  ("schemaVersion",), 'Set schemaVersion to the string "1.0".')
    check_string(manifest["slug"], "slug", 48,
                 'Use 2–48 lowercase letters, digits or hyphens, such as "focus-log".', SLUG)
    check_string(manifest["name"], "name", 120, "Use a display name of 1–120 characters.")
    check_string(manifest["description"], "description", 500, "Describe the plugin in 1–500 characters.")
    icon = manifest.get("icon", "🧩")
    check_string(icon, "icon", 16, 'Use 1–16 characters or omit icon for the default "🧩".')
    require_field(isinstance(manifest["version"], str) and re.fullmatch(SEMVER, manifest["version"]),
                  "Invalid semver version", ("version",), 'Use a version such as "1.0.0".')
    frontend = manifest["frontend"]
    permissions = manifest["permissions"]
    check_object(permissions, ("storage", "network"), (), ("permissions",))
    backend = manifest.get("backend")
    routes = set()
    match manifest["pluginType"]:
        case "FULLSTACK_SANDBOX":
            check_object(frontend, ("mode",), ("entry",), ("frontend",))
            require_field(frontend["mode"] == "IFRAME_BUNDLE", "Expected IFRAME_BUNDLE",
                          ("frontend", "mode"), 'Set frontend.mode to "IFRAME_BUNDLE".')
            entry = frontend.get("entry", "frontend/index.html")
            require_field(isinstance(entry, str) and re.fullmatch(HTML_ENTRY, entry),
                          "Invalid frontend.entry", ("frontend", "entry"),
                          'Use a bundle-relative HTML file such as "frontend/index.html".')
            check_permissions(permissions, "isolated-sqlite", "none", "FULLSTACK_SANDBOX")
            check_object(backend, ("runtime", "entry", "routes"), ("schema",), ("backend",))
            require_field(backend["runtime"] == "python-sqlite", "Invalid backend.runtime",
                          ("backend", "runtime"), 'Set backend.runtime to "python-sqlite".')
            require_field(backend["entry"] == "backend/handler.py", "Invalid backend.entry",
                          ("backend", "entry"), 'Put handle(request, db) in "backend/handler.py".')
            if "schema" in backend:
                require_field(backend["schema"] == "schema.sql", "Invalid backend.schema",
                              ("backend", "schema"), 'Put initialization SQL in "schema.sql".')
            require_field(isinstance(backend["routes"], list), "backend.routes must be an array",
                          ("backend", "routes"), "List route objects with method, path and summary.")
            for index, route in enumerate(backend["routes"]):
                path = ("backend", "routes", index)
                key = check_route(route, path, summary=True)
                require_field(key not in routes, "Duplicate backend route", (*path, "path"),
                              "Declare each method/path pair once in backend.routes.")
                routes.add(key)
            frontend = {**frontend, "entry": entry}
        case "EXTERNAL_EMBED":
            check_object(frontend, ("mode", "externalUrl"), (), ("frontend",))
            require_field(frontend["mode"] == "EXTERNAL_EMBED", "Expected EXTERNAL_EMBED",
                          ("frontend", "mode"), 'Set frontend.mode to "EXTERNAL_EMBED".')
            require_field(safe_https(frontend["externalUrl"]),
                          "frontend.externalUrl must be HTTPS and use a public host without credentials",
                          ("frontend", "externalUrl"),
                          "Use a public HTTPS URL without credentials, such as https://example.com/.",
                          code="manifest.external_url")
            require_field(backend is None, "EXTERNAL_EMBED backend must be omitted or null",
                          ("backend",), "Omit backend or set it to null for an external embed.")
            check_permissions(permissions, "none", "embed-only", "EXTERNAL_EMBED")
        case _:
            require_field(False, "Invalid pluginType", ("pluginType",),
                          "Use FULLSTACK_SANDBOX for a bundle or EXTERNAL_EMBED for a public site.")

    tools = manifest.get("agentTools", [])
    require_field(isinstance(tools, list), "agentTools must be an array", ("agentTools",),
                  "List tool objects with name, description, route and inputSchema.")
    names = set()
    for index, tool in enumerate(tools):
        path = ("agentTools", index)
        check_object(tool, ("name", "description", "route", "inputSchema"), (), path)
        for field in ("name", "description"):
            require_field(isinstance(tool[field], str) and bool(tool[field]),
                          f"Invalid tool {field}", (*path, field),
                          f"Give the agent tool a nonempty {field}.")
        require_field(tool["name"] not in names, "Duplicate agent tool name", (*path, "name"),
                      "Give each tool a distinct name within this plugin.")
        names.add(tool["name"])
        require_field(check_route(tool["route"], (*path, "route")) in routes,
                      "Agent tool references an undeclared backend route", (*path, "route"),
                      "Copy the method and path of a declared backend.routes entry.")
        require_field(isinstance(tool["inputSchema"], dict), "tool inputSchema must be an object",
                      (*path, "inputSchema"), 'Use a JSON Schema object, such as {"type":"object"}.')
    return {**manifest, "icon": icon, "frontend": frontend}


JSON_TOKEN = re.compile(r'"(?:\\.|[^"\\])*"|[^\s"{}\[\],:]+|[{}\[\],:]')


def manifest_line(source, error):
    if isinstance(error, json.JSONDecodeError):
        return error.lineno
    # Walk validated JSON tokens so identical keys in different objects keep distinct locations.
    tokens = iter(JSON_TOKEN.finditer(source))
    positions = {}

    def visit(token, path):
        positions[path] = token.start()
        if token[0] == "{":
            keys = set()
            while (key := next(tokens))[0] != "}":
                name = json.loads(key[0])
                if name in keys:
                    return key.start()
                keys.add(name)
                next(tokens)  # colon
                rejected = visit(next(tokens), (*path, name))
                if rejected is not None:
                    return rejected
                if next(tokens)[0] == "}":
                    break
        elif token[0] == "[":
            index = 0
            while (item := next(tokens))[0] != "]":
                rejected = visit(item, (*path, index))
                if rejected is not None:
                    return rejected
                index += 1
                if next(tokens)[0] == "]":
                    break
        elif token[0] in {"NaN", "Infinity", "-Infinity"} or (
            token[0][0] in "-0123456789" and not math.isfinite(float(token[0]))
            and any(marker in token[0] for marker in ".eE")
        ):
            return token.start()
        return None

    try:
        rejected = visit(next(tokens), ())
    except (StopIteration, ValueError, RecursionError):
        rejected = None
    if not getattr(error, "code", None) and rejected is not None:
        return source.count("\n", 0, rejected) + 1
    path = getattr(error, "path", ())
    while path and path not in positions:
        path = path[:-1]
    return source.count("\n", 0, positions[path]) + 1 if path in positions else None


def check_manifest(source):
    try:
        return validate_manifest(strict_json(source))
    except (ValueError, RecursionError) as error:
        message = str(error)
        hint = ("Keep one value for each key in a JSON object."
                if message.startswith("Duplicate JSON key:") else
                "Use valid JSON with double-quoted keys and finite numbers.")
        raise ValidationError(message, code=getattr(error, "code", None) or "manifest.json",
                              line=manifest_line(source, error),
                              hint=getattr(error, "hint", None) or hint) from error


def read_bundle_file(bundle, entry, limit):
    path = bundle
    for component in entry.split("/"):
        path = path / component
        require(not path.is_symlink(), f"{entry}: symbolic links are prohibited")
    require(path.is_file() and path.stat().st_nlink == 1, f"{entry}: expected a regular bundle file")
    with path.open("rb") as file:
        data = file.read(limit + 1)
    require(len(data) <= limit, f"{entry}: exceeds {limit} bytes")
    return data.decode("utf-8")


HANDLER_HINT = "Define a single top-level def handle(request, db) returning a status/body object."
DB_HINT = "Use db.query, db.query_one or db.execute with parameters for isolated plugin storage."
SCHEMA_HINT = "Use CREATE TABLE and optional seed INSERT statements in schema.sql."


def validate_handler(source):
    try:
        tree = ast.parse(source)
        handlers = [node for node in tree.body
                    if isinstance(node, ast.FunctionDef) and node.name == "handle"]
        if len(handlers) != 1:
            candidate = next((node for node in tree.body
                              if isinstance(node, ast.AsyncFunctionDef) and node.name == "handle"),
                             None)
            line = handlers[1].lineno if len(handlers) > 1 else getattr(candidate, "lineno", None)
            raise ValidationError("Expected exactly one top-level def handle(request, db)",
                                  code="handler.entrypoint", line=line, hint=HANDLER_HINT)
        handler = handlers[0]
        args = handler.args
        if ([argument.arg for argument in args.args] != ["request", "db"]
                or args.posonlyargs or args.kwonlyargs or args.defaults or args.vararg
                or args.kwarg or handler.decorator_list):
            raise ValidationError("Expected def handle(request, db)", code="handler.entrypoint",
                                  line=handler.lineno, hint=HANDLER_HINT)
        for node in ast.walk(tree):
            if isinstance(node, (ast.Import, ast.ImportFrom)):
                for alias in node.names:
                    allowed = (alias.name in SAFE_IMPORTS if isinstance(node, ast.Import)
                               else node.level == 0 and alias.name in SAFE_IMPORTS.get(node.module, ()))
                    if not allowed:
                        module = alias.name if isinstance(node, ast.Import) else node.module
                        raise ValidationError(f"Prohibited import: {module}", code="handler.import",
                                              line=alias.lineno, hint=(
                                                  "Use supported datetime or math imports. " + DB_HINT
                                              ))
            elif isinstance(node, ast.Name):
                if node.id.startswith("__") or node.id in FORBIDDEN_NAMES:
                    raise ValidationError(f"Prohibited name: {node.id}", code="handler.name",
                                          line=node.lineno, hint=(
                                              "Use ordinary functions and dictionary access. " + DB_HINT
                                          ))
            elif isinstance(node, ast.Attribute):
                if node.attr not in SAFE_ATTRIBUTES:
                    raise ValidationError(f"Prohibited attribute: {node.attr}", code="handler.attribute",
                                          line=node.end_lineno, hint=(
                                              "Use dictionary keys or supported methods. " + DB_HINT
                                          ))
            elif isinstance(node, (ast.ClassDef, ast.AsyncFunctionDef, ast.Yield, ast.YieldFrom)):
                raise ValidationError(f"Unsupported handler syntax: {type(node).__name__}",
                                      code="handler.syntax", line=node.lineno,
                                      hint="Use synchronous functions and return JSON-compatible values.")
        return compile(tree, "<plugin handler>", "exec")
    except SyntaxError as error:
        line = error.lineno
        if line is None and "\x00" in source:
            line = source.count("\n", 0, source.index("\x00")) + 1
        raise ValidationError(str(error), code="handler.syntax", line=line,
                              hint="Fix the Python syntax. " + HANDLER_HINT) from error


def sql_statements(source):
    start = 0
    for match in re.finditer(";", source):
        statement = source[start:match.end()]
        if sqlite3.complete_statement(statement):
            yield start, statement
            start = match.end()
    if source[start:].strip():
        yield start, source[start:]


def sql_authorizer(allowed):
    def authorize(action, arg1, arg2, _database, _trigger):
        denied_function = action == sqlite3.SQLITE_FUNCTION and (
            (arg2 or "").lower() in {"load_extension", "readfile", "writefile"}
        )
        pragma_table = action == sqlite3.SQLITE_READ and (arg1 or "").lower().startswith("pragma_")
        return (sqlite3.SQLITE_OK if action in allowed and not denied_function and not pragma_table
                else sqlite3.SQLITE_DENY)

    return authorize


SQL_CONTENT = re.compile(rf"{SQL_COMMENT}|\S")


def schema_error_offset(statement, message):
    first = next((token.start() for token in SQL_CONTENT.finditer(statement)
                  if not token[0].startswith(("--", "/*"))), 0)
    quoted = re.match(r'(?:near|unrecognized token:) "(.*)"', message)
    named = re.match(r"(?:not authorized to use function|no such (?:table|column|function)): (.+)",
                     message)
    if token := quoted or named:
        candidates = [match.start() for match in SQL_TOKENS.finditer(statement, first)
                      if match[0].casefold() == token[1].casefold()]
        if candidates:
            return candidates[-1]
        if (offset := statement.find(token[1], first)) >= 0:
            return offset
    return first


def sql_error_code(error):
    if (getattr(error, "sqlite_errorcode", None) == sqlite3.SQLITE_AUTH
            or "not authorized" in str(error)):
        return "sql.forbidden"
    return "sql.invalid"


def apply_schema(connection, source):
    if (offset := source.find("\x00")) >= 0:
        raise ValidationError("SQL contains a null character", code="sql.invalid",
                              line=source.count("\n", 0, offset) + 1,
                              hint="Remove the null character. " + SCHEMA_HINT)
    for match in SQL_TOKENS.finditer(source):
        if match[0].upper() in FORBIDDEN_SQL:
            raise ValidationError(f"Prohibited SQL keyword: {match[0]}", code="sql.forbidden",
                                  line=source.count("\n", 0, match.start()) + 1,
                                  hint=SCHEMA_HINT + " The runtime configures the plugin's SQLite database.")
    connection.set_authorizer(sql_authorizer(SCHEMA_ACTIONS))
    try:
        for start, statement in sql_statements(source):
            try:
                connection.execute(statement)
            except sqlite3.Error as error:
                message = str(error)
                offset = start + schema_error_offset(statement, message)
                code = sql_error_code(error)
                hint = (" Use the plugin database without file or connection operations."
                        if code == "sql.forbidden" else " Check the SQLite syntax and table names.")
                raise ValidationError(message, code=code,
                                      line=source.count("\n", 0, offset) + 1,
                                      hint=SCHEMA_HINT + hint) from error
    finally:
        connection.set_authorizer(None)


def verify(bundle_dir, *, smoke=False):
    """Validate the bundle without creating or modifying its storage."""
    bundle = Path(bundle_dir).resolve()
    diagnostics = []

    def check(entry, limit, validator):
        try:
            return validator(read_bundle_file(bundle, entry, limit))
        except (OSError, ValueError, sqlite3.Error, RecursionError) as error:
            line = getattr(error, "line", None)
            if isinstance(error, UnicodeDecodeError):
                line = error.object.count(b"\n", 0, error.start) + 1
            diagnostics.append({
                "code": getattr(error, "code", None) or "bundle.file",
                "file": entry,
                "line": line,
                "message": str(error),
                "hint": getattr(error, "hint", None) or (
                    f"Provide {entry} as a regular UTF-8 bundle file under {limit} bytes."
                ),
            })
            return None

    def check_schema(source):
        connection = sqlite3.connect(":memory:", isolation_level=None)
        try:
            connection.execute("PRAGMA trusted_schema = OFF")
            connection.setlimit(sqlite3.SQLITE_LIMIT_LENGTH, CONFIG_LIMIT)
            remaining = 200

            def interrupted():
                nonlocal remaining
                remaining -= 1
                return remaining <= 0

            connection.set_progress_handler(interrupted, 1000)
            apply_schema(connection, source)
        finally:
            connection.close()

    manifest = check("manifest.json", CONFIG_LIMIT, check_manifest)
    if manifest and manifest["pluginType"] == "FULLSTACK_SANDBOX":
        if schema := manifest["backend"].get("schema"):
            check(schema, CONFIG_LIMIT, check_schema)
        elif (bundle / "schema.sql").exists() or (bundle / "schema.sql").is_symlink():
            check("schema.sql", CONFIG_LIMIT, check_schema)
        check(manifest["backend"]["entry"], CONFIG_LIMIT, validate_handler)
        check(manifest["frontend"]["entry"], FRONTEND_LIMIT, lambda source: source)

    smoke_result = run_smoke(bundle, manifest, diagnostics) if smoke else None
    return {
        "ok": not diagnostics,
        "errors": [f'{item["file"]}: {item["message"]}' for item in diagnostics],
        "warnings": [],
        "manifest": manifest,
        "diagnostics": diagnostics,
        "smoke": smoke_result,
    }


def run_smoke(bundle, manifest, diagnostics):
    result = {"ran": False, "ok": not diagnostics, "route": None, "status": None, "error": None}
    if diagnostics:
        return {**result, "error": "Bundle validation failed"}
    backend = manifest.get("backend") or {}
    route = next((route["path"] for route in backend.get("routes", []) if route["method"] == "GET"), None)
    if route is None:
        return result

    from .executor import DEFAULT_TIMEOUT, run_worker, validate_request

    request = validate_request({"method": "GET", "path": route})
    response = run_worker(bundle, request, DEFAULT_TIMEOUT, ephemeral=True)
    status = response["status"]
    ok = 200 <= status < 300
    body = response["body"]
    message = body.get("error") if isinstance(body, dict) else None
    error = None if ok else str(message or f"Expected HTTP 2xx, received {status}")[:1024]
    if not ok:
        details = response.get("diagnostic", {})
        diagnostics.append({
            "code": details.get("code", "smoke.failed"),
            "file": manifest["backend"]["entry"],
            "line": details.get("line"),
            "message": f"GET {route}: {error}",
            "hint": details.get("hint") or (
                "Make the first declared GET route return a 2xx response on a fresh database "
                "with an empty query. Read rows via db.query and handle empty results."
            ),
        })
    return {"ran": True, "ok": ok, "route": route, "status": status, "error": error}
