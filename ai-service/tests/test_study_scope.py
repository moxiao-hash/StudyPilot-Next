from app.study_scope import (
    STUDYPILOT_SCOPE_POLICY,
    LearningScope,
    build_learning_web_query,
    build_scope_policy,
)


def test_tutorial_query_prioritizes_itheima() -> None:
    assert build_learning_web_query("推荐 Spring Boot 学习视频").startswith(
        "黑马程序员 itheima B站"
    )


def test_version_query_is_not_rewritten_as_a_tutorial_query() -> None:
    query = "Spring Boot 当前支持哪个 Java 版本？"

    assert build_learning_web_query(query) == query


def test_default_and_builtin_scope_keep_legacy_itheima_priority() -> None:
    query = "推荐 Rust 学习路线"

    assert build_learning_web_query(query).startswith("黑马程序员 itheima B站")
    assert build_learning_web_query(
        query, scope=LearningScope(subject="Java + AI", is_builtin_java_ai=True)
    ).startswith("黑马程序员 itheima B站")


def test_non_java_tutorial_query_uses_subject_bilibili_prefix() -> None:
    scope = LearningScope(subject="Rust", scope_keywords="Rust, Cargo, Tokio")

    result = build_learning_web_query("推荐 Rust 入门教程", scope=scope)

    assert result == "B站 Rust 推荐 Rust 入门教程"
    assert "黑马程序员" not in result
    assert "itheima" not in result


def test_non_java_fresh_fact_query_is_not_rewritten() -> None:
    scope = LearningScope(subject="Rust")
    query = "Rust 当前最新版本是多少？"

    assert build_learning_web_query(query, scope=scope) == query


def test_non_tutorial_query_is_not_rewritten_for_custom_scope() -> None:
    scope = LearningScope(subject="物理")

    assert build_learning_web_query("牛顿第二定律是什么", scope=scope) == "牛顿第二定律是什么"


def test_custom_scope_with_blank_subject_does_not_inject_prefix() -> None:
    scope = LearningScope(subject="  ")

    assert build_learning_web_query("推荐学习视频", scope=scope) == "推荐学习视频"


def test_build_scope_policy_defaults_to_legacy_java_ai_policy() -> None:
    assert build_scope_policy() == STUDYPILOT_SCOPE_POLICY
    assert (
        build_scope_policy(
            LearningScope(subject="Java + AI", is_builtin_java_ai=True)
        )
        == STUDYPILOT_SCOPE_POLICY
    )


def test_build_scope_policy_generalizes_for_custom_scope() -> None:
    policy = build_scope_policy(
        LearningScope(subject="Rust", scope_keywords="Rust, Cargo, Tokio")
    )

    assert "Rust" in policy
    assert "Rust, Cargo, Tokio" in policy
    assert "仅服务于当前 Java + AI" not in policy
