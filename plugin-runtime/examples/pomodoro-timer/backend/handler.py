from datetime import datetime, timezone

SESSION_FIELDS = "id, topic, duration_minutes AS durationMinutes, completed_at AS completedAt, note"


def error(status, message):
    return {"status": status, "body": {"error": message}}


def handle(request, db):
    method, path = request["method"], request["path"]
    if method == "GET" and path == "/sessions":
        sessions = db.query(
            "SELECT " + SESSION_FIELDS + " FROM pomodoro_sessions ORDER BY id DESC LIMIT 100"
        )
        return {"status": 200, "body": {"sessions": sessions}}

    if method == "GET" and path == "/stats":
        stats = db.query_one(
            "SELECT COUNT(*) AS totalSessions, COALESCE(SUM(duration_minutes), 0) AS totalMinutes "
            "FROM pomodoro_sessions"
        )
        return {"status": 200, "body": stats}

    body = request["body"]
    if not isinstance(body, dict):
        return error(400, "请求体必须是对象")

    if method == "POST" and path == "/sessions":
        topic, duration, note = body.get("topic"), body.get("durationMinutes"), body.get("note", "")
        if not isinstance(topic, str) or not 1 <= len(topic.strip()) <= 120 or "\x00" in topic:
            return error(400, "请填写 1 至 120 字的专注主题")
        if (not isinstance(duration, int) or isinstance(duration, bool)
                or not 1 <= duration <= 1440):
            return error(400, "专注时长必须是 1 至 1440 之间的整数分钟")
        if not isinstance(note, str) or len(note) > 500 or "\x00" in note:
            return error(400, "备注最多 500 字")
        session = db.query_one(
            "INSERT INTO pomodoro_sessions (topic, duration_minutes, completed_at, note) "
            "VALUES (?, ?, ?, ?) RETURNING " + SESSION_FIELDS,
            (topic.strip(), duration, datetime.now(timezone.utc).isoformat(), note.strip()),
        )
        return {"status": 201, "body": session}

    if method == "DELETE" and path == "/sessions/delete":
        session_id = body.get("id")
        if (not isinstance(session_id, int) or isinstance(session_id, bool)
                or not 0 < session_id < 2**63):
            return error(400, "专注记录 ID 无效")
        if not db.execute("DELETE FROM pomodoro_sessions WHERE id = ?", (session_id,)):
            return error(404, "专注记录不存在")
        return {"status": 200, "body": {"id": session_id}}

    return error(404, "路由不存在")
