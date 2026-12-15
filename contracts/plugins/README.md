# Plugin Bundle v1

`manifest.json` is a UTF-8 JSON object validated against the [Draft 2020-12 schema](plugin-manifest.v1.schema.json) and the runtime's file and route checks. Unknown properties are rejected except inside an agent tool's free-form `inputSchema`.

| Manifest field | Value |
| --- | --- |
| `schemaVersion` | Required. `"1.0"`. |
| `slug` | Required. Matches `^[a-z0-9][a-z0-9-]{1,47}$` and is unique within the owner's plugins. |
| `name` | Required. 1–120 characters. |
| `version` | Required. Semantic Versioning 2.0.0, such as `"1.0.0"` or `"1.1.0-rc.1"`. |
| `description` | Required. 1–500 characters. |
| `icon` | 1–16 characters. The runtime supplies `"🧩"` when omitted. |
| `pluginType` | Required. `FULLSTACK_SANDBOX` or `EXTERNAL_EMBED`. |
| `frontend` | Required. The sandboxed HTML entry or HTTPS embed. |
| `backend` | Required for full-stack bundles. Omit or use `null` for external embeds. |
| `permissions` | Required. Both `storage` and `network` are declared. |
| `agentTools` | Optional array of tool declarations. |

## Full-stack bundle

Use frontend mode `IFRAME_BUNDLE` and permissions `{"storage":"isolated-sqlite","network":"none"}`. The frontend entry defaults to `frontend/index.html`. An explicit entry must be a relative `.html` file inside `frontend/` without traversal segments. HTML must be UTF-8 and at most 256 KiB. Include CSS and JavaScript inline. The browser runs the document in an opaque-origin iframe and its CSP blocks network resource loads and form submissions.

The backend declares `runtime: "python-sqlite"`, `entry: "backend/handler.py"`, and a `routes` array of objects with `method`, `path`, and nonempty `summary`. Methods are `GET`, `POST`, `PUT`, `PATCH`, and `DELETE`. Paths are literal absolute plugin routes without query strings, fragments, or dot segments. Every method/path pair is unique. Set `schema: "schema.sql"` to declare the initialization file. If a root `schema.sql` is present, the runtime validates and uses it even when the field is omitted.

The handler defines `def handle(request, db)`. Requests carry `method`, `path`, `query`, `body`, `userId`, `pluginId`, and `spaceId`. Return `{"status": 200, "body": ..., "headers": {}}`. Headers are optional string values. The runtime adds a `logs` array from `print()`. Use `db.query(sql, params)` for a list of row objects, `db.query_one(sql, params)` for one row or `None`, and `db.execute(sql, params)` for the affected row count. Bind values through `params`. SQLite lives at `storage/plugin.sqlite3` within each installed bundle. Schema initialization and each handler invocation have their own transaction. Responses with status 400 or above, exceptions, and oversized responses roll back handler changes.

The verifier rejects `ATTACH`, `DETACH`, `PRAGMA`, and `LOAD_EXTENSION` in schema SQL, and the SQLite authorizer restricts statements at execution time. The Python worker uses a restricted subset of built-ins, attributes, and imports. Supported import exports are defined in the runtime validator and include selected functions from `math` and types from `datetime`. Invocation runs in a child process with an explicit environment, a 5-second default timeout, and a 512 KiB output cap. These checks provide application-level isolation. OS-level isolation requires a separate process security boundary.

Call `window.StudyPilotPlugin.invoke(method, path, payload)` from the iframe. A GET payload is the query object. For other methods, the payload is the body. The promise resolves to `{status, body, headers, logs}` for completed calls and rejects when the bridge or gateway fails. Read `status` before using `body`.

## External embed

Use frontend mode `EXTERNAL_EMBED` with `externalUrl` set to an absolute `https://` URL with a public host and without credentials. The local verifier rejects localhost and nonpublic IP literals without resolving the host or making an HTTP request. Use permissions `{"storage":"none","network":"embed-only"}`. The embedded site must permit framing. External embeds have no backend routes or host bridge.

## Agent tool declarations

Each declaration has a unique, nonempty `name`, a nonempty `description`, a `route` with the `method` and `path` of a declared backend route, and an `inputSchema` object. Stage 3 validates this metadata. Dynamic tool registration is reserved for Stage 4.

## Local CLI

From `plugin-runtime/`, with Python 3.12:

```sh
python -m plugin_runtime.cli verify --bundle-dir examples/pomodoro-timer --smoke
python -m plugin_runtime.cli init --bundle-dir examples/vocab-flashcards
printf '%s\n' '{"method":"GET","path":"/cards","query":{},"body":null}' |
  python -m plugin_runtime.cli invoke --bundle-dir examples/vocab-flashcards
```

`verify` returns `{ok, errors, warnings, manifest, diagnostics, smoke}` and exits 1 on validation or smoke failure. Each diagnostic contains `code`, the bundle-relative `file`, a one-based `line` or `null`, `message`, and an actionable `hint`. For SQL errors where SQLite reports no offending token, the line identifies the start of the statement.

Without `--smoke`, `smoke` is `null`. With it, `smoke` contains `ran`, `ok`, `route`, `status`, and `error`. After static validation, the runtime sends an empty query to the first declared GET route using a fresh in-memory SQLite database. A 2xx response passes. Bundles without a GET route skip execution and pass if static validation succeeded. The check leaves installed storage untouched.

`init` initializes storage idempotently and exits 1 for failures. `invoke` reads JSON from stdin and returns the invocation envelope on stdout. Read its `status` for plugin or runtime failures.
