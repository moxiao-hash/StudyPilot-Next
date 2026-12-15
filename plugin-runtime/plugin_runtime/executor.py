import builtins
import importlib
import json
import os
import selectors
import signal
import sqlite3
import subprocess
import sys
import tempfile
import time
import traceback
from contextlib import closing
from pathlib import Path
from types import SimpleNamespace

from .validator import (
    CONFIG_LIMIT,
    DATA_ACTIONS,
    DB_HINT,
    METHODS,
    SAFE_IMPORTS,
    ValidationError,
    apply_schema,
    read_bundle_file,
    route_path,
    sql_authorizer,
    sql_error_code,
    strict_json,
    validate_handler,
    verify,
)

OUTPUT_LIMIT = 512 * 1024
DEFAULT_TIMEOUT = 5.0
RUNTIME_DIR = Path(__file__).resolve().parent.parent
WORKER = (
    "import sys; sys.path.insert(0, sys.argv.pop(1)); "
    "from plugin_runtime.executor import worker; "
    'worker(float(sys.argv[1]), ephemeral=sys.argv[2] == "memory")'
)
BUILTIN_NAMES = (
    "abs", "all", "any", "bool", "bytes", "dict", "enumerate", "filter", "float",
    "int", "isinstance", "len", "list", "map", "max", "min", "next", "range",
    "repr", "reversed", "round", "set", "sorted", "str", "sum", "tuple", "zip",
    "Exception", "IndexError", "KeyError", "RuntimeError", "TypeError", "ValueError",
)


class OutputLimitError(ValueError):
    pass


def response(status, body, headers=None, logs=None):
    return {"status": status, "body": body, "headers": headers or {}, "logs": logs or []}


def failure(status, message):
    return response(status, {"error": message})


def json_bytes(value):
    try:
        return json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8")
    except UnicodeEncodeError:
        return json.dumps(value, allow_nan=False).encode("utf-8")


def validate_request(request):
    if not isinstance(request, dict):
        raise ValidationError("Request must be an object")
    method, path = request.get("method"), request.get("path")
    if not isinstance(method, str) or method not in METHODS or not route_path(path):
        raise ValidationError("Invalid request method or path")
    query = request.get("query", {})
    if not isinstance(query, dict):
        raise ValidationError("Request query must be an object")
    for field in ("userId", "pluginId", "spaceId"):
        value = request.get(field)
        if value is not None and (not isinstance(value, str) or "\x00" in value):
            raise ValidationError(f"Invalid request {field}")
    return {**request, "query": query, "body": request.get("body")}


def invoke(bundle_dir, request, *, timeout=DEFAULT_TIMEOUT):
    try:
        request = validate_request(request)
    except ValidationError as error:
        return failure(400, str(error))
    return run_worker(bundle_dir, request, timeout)


def initialize(bundle_dir, *, timeout=DEFAULT_TIMEOUT):
    return run_worker(bundle_dir, None, timeout)


def run_worker(bundle_dir, request, timeout, *, ephemeral=False):
    bundle = Path(bundle_dir).resolve()
    if not bundle.is_dir():
        return failure(400, "Bundle directory does not exist")
    plugin_id = (request or {}).get("pluginId") or os.environ.get("STUDYPILOT_PLUGIN_ID") or bundle.name
    env = {
        "PATH": os.defpath,
        "PYTHONNOUSERSITE": "1",
        "PYTHONDONTWRITEBYTECODE": "1",
        "PYTHONUTF8": "1",
        "PYTHONPATH": str(RUNTIME_DIR),
        "STUDYPILOT_PLUGIN_ID": plugin_id,
        "STUDYPILOT_PLUGIN_DIR": str(bundle),
    }
    try:
        data = json_bytes(request)
        if len(data) > CONFIG_LIMIT:
            return failure(413, "Plugin request exceeds 512 KiB")
        with tempfile.TemporaryFile() as stdin:
            stdin.write(data)
            stdin.seek(0)
            with subprocess.Popen(
                [sys.executable, "-I", "-S", "-B", "-X", "utf8", "-c", WORKER,
                 str(RUNTIME_DIR), str(timeout), "memory" if ephemeral else "bundle"],
                stdin=stdin, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                cwd=bundle, env=env,
            ) as process:
                deadline = time.monotonic() + timeout
                try:
                    result = read_worker_output(process.stdout, deadline)
                    status = process.wait(timeout=max(0, deadline - time.monotonic()))
                    if status == -signal.SIGALRM:
                        return failure(504, "Plugin execution timed out")
                    if status != 0:
                        return failure(502, "Plugin subprocess failed")
                    return strict_json(result)
                finally:
                    if process.poll() is None:
                        process.kill()
    except (TimeoutError, subprocess.TimeoutExpired):
        return failure(504, "Plugin execution timed out")
    except OutputLimitError:
        return failure(502, "Plugin output exceeds 512 KiB")
    except (OSError, ValueError, TypeError):
        return failure(502, "Plugin subprocess could not complete")


def read_worker_output(stream, deadline):
    output = bytearray()
    with selectors.DefaultSelector() as selector:
        selector.register(stream, selectors.EVENT_READ)
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0 or not selector.select(remaining):
                raise TimeoutError
            chunk = os.read(stream.fileno(), min(65536, OUTPUT_LIMIT + 1 - len(output)))
            if not chunk:
                return output
            output.extend(chunk)
            if len(output) > OUTPUT_LIMIT:
                raise OutputLimitError


def database_path(bundle):
    storage = bundle / "storage"
    storage.mkdir(mode=0o700, exist_ok=True)
    if storage.is_symlink() or not storage.is_dir():
        raise ValidationError("Invalid plugin storage directory")
    database = storage / "plugin.sqlite3"
    for suffix in ("", "-journal", "-wal", "-shm"):
        path = storage / (database.name + suffix)
        if path.is_symlink() or (path.exists() and (not path.is_file() or path.stat().st_nlink != 1)):
            raise ValidationError("Invalid plugin database file")
    return database


def initialize_database(connection, bundle, schema):
    connection.execute("PRAGMA trusted_schema = OFF")
    connection.execute("PRAGMA foreign_keys = ON")
    connection.setconfig(sqlite3.SQLITE_DBCONFIG_DEFENSIVE, True)
    connection.setlimit(sqlite3.SQLITE_LIMIT_LENGTH, OUTPUT_LIMIT)
    with connection:
        connection.execute("BEGIN IMMEDIATE")
        initialized = connection.execute("PRAGMA user_version").fetchone()[0]
        if not initialized:
            if schema:
                apply_schema(connection, read_bundle_file(bundle, schema, CONFIG_LIMIT))
            connection.execute("PRAGMA user_version = 1")


class PluginDatabase:
    def __init__(self, connection):
        self._connection = connection

    def query(self, sql, params=()):
        rows = self._connection.execute(sql, params)
        return [dict(row) for row in rows]

    def query_one(self, sql, params=()):
        row = self._connection.execute(sql, params).fetchone()
        return None if row is None else dict(row)

    def execute(self, sql, params=()):
        return self._connection.execute(sql, params).rowcount


def restricted_import(name, _globals=None, _locals=None, fromlist=(), level=0):
    exports = ("time", "localtime", "gmtime") if name == "time" else SAFE_IMPORTS.get(name)
    if level or not exports or any(item not in exports for item in (fromlist or ())):
        raise ImportError("Import prohibited")
    module = importlib.import_module(name)
    return SimpleNamespace(**{item: getattr(module, item) for item in exports})


def execute_handler(bundle, manifest, connection, request):
    logs = []
    log_bytes = 0

    def log(*values, sep=" ", end="\n"):
        nonlocal log_bytes
        text = sep.join(map(str, values)) + end
        log_bytes += len(text.encode("utf-8")) + 3
        if log_bytes > OUTPUT_LIMIT:
            raise OutputLimitError
        logs.append(text.removesuffix("\n"))

    allowed_builtins = {name: getattr(builtins, name) for name in BUILTIN_NAMES}
    allowed_builtins.update(print=log, __import__=restricted_import)
    namespace = {"__builtins__": allowed_builtins}
    handler = validate_handler(read_bundle_file(bundle, manifest["backend"]["entry"], CONFIG_LIMIT))

    with connection:
        connection.execute("BEGIN IMMEDIATE")
        connection.set_authorizer(sql_authorizer(DATA_ACTIONS))
        try:
            exec(handler, namespace)  # noqa: S102
            result = namespace["handle"](request, PluginDatabase(connection))
            if not isinstance(result, dict):
                raise ValidationError("Handler must return a response object")
            status, headers = result.get("status"), result.get("headers", {})
            if type(status) is not int or not 200 <= status <= 599 or not isinstance(headers, dict):
                raise ValidationError("Invalid plugin response status or headers")
            if not all(isinstance(key, str) and isinstance(value, str)
                       for key, value in headers.items()):
                raise ValidationError("Plugin response header names and values must be strings")
            encoded = json_bytes(response(status, result.get("body"), headers, logs))
            if len(encoded) + 1 > OUTPUT_LIMIT:
                raise OutputLimitError
        finally:
            connection.set_authorizer(None)
        if status >= 400:
            connection.rollback()
    return encoded


def run_bundle(bundle, request, *, ephemeral=False):
    verified = verify(bundle)
    if not verified["ok"]:
        return json_bytes(failure(400, "Bundle validation failed"))
    manifest = verified["manifest"]
    if manifest["pluginType"] != "FULLSTACK_SANDBOX":
        return json_bytes(response(200, None) if request is None else
                          failure(400, "Plugin has no backend"))
    if request is not None and not any(
        (route["method"], route["path"]) == (request["method"], request["path"])
        for route in manifest["backend"]["routes"]
    ):
        return json_bytes(failure(404, "Plugin route is not declared"))

    schema = manifest["backend"].get("schema")
    if not schema and (bundle / "schema.sql").is_file():
        schema = "schema.sql"
    database = ":memory:" if ephemeral else database_path(bundle)
    with closing(sqlite3.connect(database, timeout=DEFAULT_TIMEOUT)) as connection:
        connection.row_factory = sqlite3.Row
        initialize_database(connection, bundle, schema)
        if request is None:
            return json_bytes(response(200, None))
        try:
            return execute_handler(bundle, manifest, connection, request)
        except sqlite3.Error as error:
            if not ephemeral:
                raise
            frames = traceback.extract_tb(error.__traceback__)
            line = next((frame.lineno for frame in reversed(frames)
                         if frame.filename == "<plugin handler>"), None)
            code = sql_error_code(error)
            hint = (DB_HINT + " Leave file and connection settings to the runtime."
                    if code == "sql.forbidden" else
                    DB_HINT + " Check the SQL and the tables defined in schema.sql.")
            result = failure(500, str(error)[:1024])
            result["diagnostic"] = {"code": code, "line": line, "hint": hint}
            return json_bytes(result)


def worker(timeout, *, ephemeral=False):
    # A worker's wall-clock deadline also applies if its CLI parent exits.
    signal.setitimer(signal.ITIMER_REAL, timeout)
    try:
        request = strict_json(sys.stdin.buffer.read(CONFIG_LIMIT + 1))
        result = run_bundle(Path.cwd(), request, ephemeral=ephemeral)
    except OutputLimitError:
        result = json_bytes(failure(502, "Plugin output exceeds 512 KiB"))
    except Exception:  # noqa: BLE001
        result = json_bytes(failure(500, "Plugin execution failed"))
    sys.stdout.buffer.write(result)
