import ast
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
    pass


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
        return bool(parsed.hostname and parsed.username is None and parsed.port != 0)
    except ValueError:
        return False


def route_path(path):
    return (
        isinstance(path, str) and re.fullmatch(ROUTE_PATH, path) is not None
        and not any(segment in {".", ".."} for segment in path.split("/"))
    )


def check_object(value, required, optional, label):
    require(isinstance(value, dict), f"{label} must be an object")
    missing = set(required) - value.keys()
    unknown = value.keys() - set(required) - set(optional)
    require(not missing, f"{label} missing fields: {', '.join(sorted(missing))}")
    require(not unknown, f"{label} unknown fields: {', '.join(sorted(unknown))}")


def check_string(value, name, maximum, pattern=None):
    require(isinstance(value, str) and 1 <= len(value) <= maximum, f"Invalid {name}")
    if pattern:
        require(re.fullmatch(pattern, value) is not None, f"Invalid {name}")


def check_route(route, label, summary=False):
    required = ("method", "path", "summary") if summary else ("method", "path")
    check_object(route, required, (), label)
    require(isinstance(route["method"], str) and route["method"] in METHODS,
            f"Invalid {label}.method")
    require(route_path(route["path"]), f"Invalid {label}.path")
    if summary:
        require(isinstance(route["summary"], str) and bool(route["summary"]),
                f"Invalid {label}.summary")
    return route["method"], route["path"]


def validate_manifest(manifest):
    check_object(
        manifest,
        ("schemaVersion", "slug", "name", "version", "description", "pluginType",
         "frontend", "permissions"),
        ("icon", "backend", "agentTools"), "manifest",
    )
    require(manifest["schemaVersion"] == "1.0", "schemaVersion must be 1.0")
    check_string(manifest["slug"], "slug", 48, SLUG)
    check_string(manifest["name"], "name", 120)
    check_string(manifest["description"], "description", 500)
    icon = manifest.get("icon", "🧩")
    check_string(icon, "icon", 16)
    require(isinstance(manifest["version"], str) and re.fullmatch(SEMVER, manifest["version"]),
            "Invalid semver version")
    frontend = manifest["frontend"]
    permissions = manifest["permissions"]
    check_object(permissions, ("storage", "network"), (), "permissions")
    backend = manifest.get("backend")
    routes = set()
    match manifest["pluginType"]:
        case "FULLSTACK_SANDBOX":
            check_object(frontend, ("mode",), ("entry",), "frontend")
            require(frontend["mode"] == "IFRAME_BUNDLE", "Expected IFRAME_BUNDLE")
            entry = frontend.get("entry", "frontend/index.html")
            require(isinstance(entry, str) and re.fullmatch(HTML_ENTRY, entry),
                    "Invalid frontend.entry")
            require(permissions == {"storage": "isolated-sqlite", "network": "none"},
                    "FULLSTACK_SANDBOX requires isolated-sqlite and network none")
            check_object(backend, ("runtime", "entry", "routes"), ("schema",), "backend")
            require(backend["runtime"] == "python-sqlite", "Invalid backend.runtime")
            require(backend["entry"] == "backend/handler.py", "Invalid backend.entry")
            if "schema" in backend:
                require(backend["schema"] == "schema.sql", "Invalid backend.schema")
            require(isinstance(backend["routes"], list), "backend.routes must be an array")
            for route in backend["routes"]:
                key = check_route(route, "backend.routes[]", summary=True)
                require(key not in routes, "Duplicate backend route")
                routes.add(key)
            frontend = {**frontend, "entry": entry}
        case "EXTERNAL_EMBED":
            check_object(frontend, ("mode", "externalUrl"), (), "frontend")
            require(frontend["mode"] == "EXTERNAL_EMBED", "Expected EXTERNAL_EMBED")
            require(safe_https(frontend["externalUrl"]), "frontend.externalUrl must be HTTPS")
            require(backend is None, "EXTERNAL_EMBED backend must be omitted or null")
            require(permissions == {"storage": "none", "network": "embed-only"},
                    "EXTERNAL_EMBED requires storage none and embed-only")
        case _:
            raise ValidationError("Invalid pluginType")

    tools = manifest.get("agentTools", [])
    require(isinstance(tools, list), "agentTools must be an array")
    names = set()
    for tool in tools:
        check_object(tool, ("name", "description", "route", "inputSchema"), (), "agentTools[]")
        for field in ("name", "description"):
            require(isinstance(tool[field], str) and bool(tool[field]), f"Invalid tool {field}")
        require(tool["name"] not in names, "Duplicate agent tool name")
        names.add(tool["name"])
        require(check_route(tool["route"], "agentTools[].route") in routes,
                "Agent tool references an undeclared backend route")
        require(isinstance(tool["inputSchema"], dict), "tool inputSchema must be an object")
    return {**manifest, "icon": icon, "frontend": frontend}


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


def validate_handler(source):
    tree = ast.parse(source)
    handlers = [node for node in tree.body
                if isinstance(node, ast.FunctionDef) and node.name == "handle"]
    require(len(handlers) == 1, "Expected exactly one top-level def handle(request, db)")
    handler = handlers[0]
    args = handler.args
    require([argument.arg for argument in args.args] == ["request", "db"]
            and not (args.posonlyargs or args.kwonlyargs or args.defaults
                     or args.vararg or args.kwarg or handler.decorator_list),
            "Expected def handle(request, db)")
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                require(alias.name in SAFE_IMPORTS, f"Prohibited import: {alias.name}")
        elif isinstance(node, ast.ImportFrom):
            exports = SAFE_IMPORTS.get(node.module, ())
            require(node.level == 0 and all(alias.name in exports for alias in node.names),
                    f"Prohibited import: {node.module}")
        elif isinstance(node, ast.Name):
            require(not (node.id.startswith("__") or node.id in FORBIDDEN_NAMES),
                    f"Prohibited name: {node.id}")
        elif isinstance(node, ast.Attribute):
            require(node.attr in SAFE_ATTRIBUTES,
                    f"Prohibited attribute: {node.attr}")
        elif isinstance(node, (ast.ClassDef, ast.AsyncFunctionDef, ast.Yield, ast.YieldFrom)):
            raise ValidationError(f"Unsupported handler syntax: {type(node).__name__}")
    return compile(tree, "<plugin handler>", "exec")


def sql_statements(source):
    start = 0
    for match in re.finditer(";", source):
        statement = source[start:match.end()]
        if sqlite3.complete_statement(statement):
            yield statement
            start = match.end()
    if source[start:].strip():
        yield source[start:]


def sql_authorizer(allowed):
    def authorize(action, arg1, arg2, _database, _trigger):
        denied_function = action == sqlite3.SQLITE_FUNCTION and (
            (arg2 or "").lower() in {"load_extension", "readfile", "writefile"}
        )
        pragma_table = action == sqlite3.SQLITE_READ and (arg1 or "").lower().startswith("pragma_")
        return (sqlite3.SQLITE_OK if action in allowed and not denied_function and not pragma_table
                else sqlite3.SQLITE_DENY)

    return authorize


def apply_schema(connection, source):
    for match in SQL_TOKENS.finditer(source):
        require(match[0].upper() not in FORBIDDEN_SQL,
                f"Prohibited SQL keyword: {match[0]}")
    connection.set_authorizer(sql_authorizer(SCHEMA_ACTIONS))
    try:
        for statement in sql_statements(source):
            connection.execute(statement)
    finally:
        connection.set_authorizer(None)


def verify(bundle_dir):
    """Validate the bundle without creating or modifying its storage."""
    bundle = Path(bundle_dir).resolve()
    errors = []

    def check(entry, limit, validator):
        try:
            return validator(read_bundle_file(bundle, entry, limit))
        except (OSError, ValueError, SyntaxError, sqlite3.Error, RecursionError) as error:
            errors.append(f"{entry}: {error}")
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

    manifest = check("manifest.json", CONFIG_LIMIT, lambda src: validate_manifest(strict_json(src)))
    if manifest and manifest["pluginType"] == "FULLSTACK_SANDBOX":
        if schema := manifest["backend"].get("schema"):
            check(schema, CONFIG_LIMIT, check_schema)
        elif (bundle / "schema.sql").exists() or (bundle / "schema.sql").is_symlink():
            check("schema.sql", CONFIG_LIMIT, check_schema)
        check(manifest["backend"]["entry"], CONFIG_LIMIT, validate_handler)
        check(manifest["frontend"]["entry"], FRONTEND_LIMIT, lambda source: source)
    return {"ok": not errors, "errors": errors, "warnings": [], "manifest": manifest}
