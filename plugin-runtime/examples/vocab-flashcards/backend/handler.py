from datetime import date, timedelta

INTERVALS = (1, 2, 4, 7, 15)
CARD_FIELDS = "id, word, meaning, repetitions, due_date AS dueDate"


def error(status, message):
    return {"status": status, "body": {"error": message}}


def handle(request, db):
    method, path = request["method"], request["path"]
    body = request["body"]
    today = date.today().isoformat()

    if method == "GET" and path == "/cards":
        due_only = request["query"].get("due") in (True, "true", "1")
        cards = db.query(
            "SELECT " + CARD_FIELDS + " FROM cards "
            "WHERE (? = 0 OR due_date <= ?) ORDER BY due_date, id",
            (due_only, today),
        )
        return {"status": 200, "body": {"cards": cards}}

    if method == "GET" and path == "/stats":
        stats = db.query_one(
            "SELECT COUNT(*) AS total, COUNT(CASE WHEN due_date <= ? THEN 1 END) AS due, "
            "COUNT(CASE WHEN repetitions > 0 THEN 1 END) AS reviewed FROM cards",
            (today,),
        )
        return {"status": 200, "body": stats}

    if not isinstance(body, dict):
        return error(400, "请求体必须是对象")
    if method == "POST" and path == "/cards":
        word, meaning = body.get("word"), body.get("meaning")
        if not isinstance(word, str) or not isinstance(meaning, str):
            return error(400, "请填写单词和释义")
        word, meaning = word.strip(), meaning.strip()
        if not (1 <= len(word) <= 120 and 1 <= len(meaning) <= 500):
            return error(400, "单词最多 120 字，释义最多 500 字")
        card = db.query_one(
            "INSERT INTO cards (word, meaning, due_date) VALUES (?, ?, ?) RETURNING " + CARD_FIELDS,
            (word, meaning, today),
        )
        return {"status": 201, "body": card}

    card_id = body.get("id")
    if not isinstance(card_id, int) or isinstance(card_id, bool) or not 0 < card_id < 2**63:
        return error(400, "闪卡 ID 无效")
    if method == "DELETE" and path == "/cards/delete":
        if not db.execute("DELETE FROM cards WHERE id = ?", (card_id,)):
            return error(404, "闪卡不存在")
        return {"status": 200, "body": {"id": card_id}}

    if method == "POST" and path == "/cards/review":
        card = db.query_one("SELECT repetitions FROM cards WHERE id = ?", (card_id,))
        if card is None:
            return error(404, "闪卡不存在")
        interval = INTERVALS[min(card["repetitions"], len(INTERVALS) - 1)]
        due_date = (date.today() + timedelta(days=interval)).isoformat()
        updated = db.query_one(
            "UPDATE cards SET repetitions = repetitions + 1, due_date = ? WHERE id = ? "
            "RETURNING " + CARD_FIELDS,
            (due_date, card_id),
        )
        return {"status": 200, "body": {**updated, "intervalDays": interval}}

    return error(404, "路由不存在")
