-- Keep grading and self-assessments in the space where the attempt started.
ALTER TABLE quiz_attempts ADD COLUMN space_id VARCHAR(36);

-- A generated key preserves uniqueness before the owner has a space, since NULLs in
-- a unique index would otherwise allow duplicate rows.
ALTER TABLE mastery_records ADD COLUMN space_key VARCHAR(36) GENERATED ALWAYS AS (COALESCE(space_id, ''));
ALTER TABLE mastery_records ADD CONSTRAINT uk_mastery_owner_space_point UNIQUE (owner_id, space_key, knowledge_point);
ALTER TABLE mastery_records DROP INDEX uk_mastery_owner_point;

ALTER TABLE wrong_question_entries ADD COLUMN space_key VARCHAR(36) GENERATED ALWAYS AS (COALESCE(space_id, ''));
ALTER TABLE wrong_question_entries ADD CONSTRAINT uk_wrong_question_owner_space_source UNIQUE (owner_id, space_key, source_question_id);
ALTER TABLE wrong_question_entries DROP INDEX uk_wrong_question_owner_source;
