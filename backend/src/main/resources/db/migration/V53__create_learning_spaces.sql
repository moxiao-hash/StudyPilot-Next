-- Stage 1A：通用学习空间与多路线骨架泛化（共享契约冻结版）
-- 新增列全部可空，保证与既有数据 100% 向后兼容；历史 space_id IS NULL 记录归属默认 BUILTIN_TEMPLATE 空间。

CREATE TABLE learning_spaces (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(36) NOT NULL,
    name VARCHAR(120) NOT NULL,
    subject VARCHAR(120) NOT NULL,
    description VARCHAR(1000),
    scope_keywords VARCHAR(1000),
    space_type VARCHAR(20) NOT NULL,
    template_id VARCHAR(36),
    user_roadmap_id VARCHAR(36),
    active_slot VARCHAR(20),
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_learning_space_active_slot UNIQUE (owner_id, active_slot),
    CONSTRAINT fk_learning_spaces_owner FOREIGN KEY (owner_id) REFERENCES app_users (id)
);

CREATE INDEX idx_learning_spaces_owner_archived ON learning_spaces (owner_id, archived);

ALTER TABLE roadmap_templates ADD COLUMN owner_id VARCHAR(36);
ALTER TABLE roadmap_templates ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_roadmap_templates_owner_space ON roadmap_templates (owner_id, space_id);

ALTER TABLE user_roadmaps ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_user_roadmaps_owner_space ON user_roadmaps (owner_id, space_id);

ALTER TABLE materials ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_materials_owner_space ON materials (owner_id, space_id);

ALTER TABLE learning_goals ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_learning_goals_owner_space ON learning_goals (owner_id, space_id);

ALTER TABLE learning_plans ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_learning_plans_owner_space ON learning_plans (owner_id, space_id);

ALTER TABLE learning_tasks ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_learning_tasks_owner_space ON learning_tasks (owner_id, space_id);

ALTER TABLE wrong_question_entries ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_wrong_questions_owner_space ON wrong_question_entries (owner_id, space_id);

ALTER TABLE mastery_records ADD COLUMN space_id VARCHAR(36);
CREATE INDEX idx_mastery_owner_space ON mastery_records (owner_id, space_id);
