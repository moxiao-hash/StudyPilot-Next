ALTER TABLE roadmap_nodes ADD COLUMN lecture_markdown LONGTEXT NULL;
ALTER TABLE roadmap_nodes ADD COLUMN content_generation_status VARCHAR(20) NOT NULL DEFAULT 'READY';

CREATE TABLE course_import_sessions (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(36) NOT NULL,
    space_id VARCHAR(36) NOT NULL,
    topic VARCHAR(200) NOT NULL,
    goal VARCHAR(1000),
    source_mode VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    specified_urls_json LONGTEXT,
    sources_json LONGTEXT NOT NULL,
    outline_json LONGTEXT NOT NULL,
    warnings_json LONGTEXT,
    result_summary_json LONGTEXT,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_course_import_owner FOREIGN KEY (owner_id) REFERENCES app_users (id),
    CONSTRAINT fk_course_import_space FOREIGN KEY (space_id) REFERENCES learning_spaces (id)
);

CREATE INDEX idx_course_import_owner_space ON course_import_sessions (owner_id, space_id, created_at);
