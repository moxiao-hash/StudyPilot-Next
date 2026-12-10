package com.moxiao.studypilot.courseimport;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CourseImportMigrationTest {
    @Test
    void preservesExistingNodesAndRequiresExistingOwnerAndSpaceForSessions() {
        try (var dataSource = new SingleConnectionDataSource(
                "jdbc:h2:mem:course_import_" + UUID.randomUUID() + ";MODE=MySQL", "sa", "", true)) {
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("CREATE TABLE app_users (id VARCHAR(36) PRIMARY KEY)");
            jdbc.execute("CREATE TABLE learning_spaces (id VARCHAR(36) PRIMARY KEY)");
            jdbc.execute("CREATE TABLE roadmap_nodes (id VARCHAR(100) PRIMARY KEY)");
            jdbc.update("INSERT INTO app_users VALUES ('owner')");
            jdbc.update("INSERT INTO learning_spaces VALUES ('space')");
            jdbc.update("INSERT INTO roadmap_nodes VALUES ('old-node')");
            new ResourceDatabasePopulator(new ClassPathResource(
                    "db/migration/V55__create_course_imports_and_node_lectures.sql")).execute(dataSource);

            assertThat(jdbc.queryForObject("SELECT content_generation_status FROM roadmap_nodes", String.class))
                    .isEqualTo("READY");
            assertThat(jdbc.queryForObject("SELECT lecture_markdown FROM roadmap_nodes", String.class)).isNull();
            String insert = """
                    INSERT INTO course_import_sessions (id, owner_id, space_id, topic, source_mode, status,
                        sources_json, outline_json, created_at, updated_at)
                    VALUES (?, ?, ?, 'Rust', 'AUTO_DISCOVERY', 'WAITING_CONFIRMATION', '[]', '{}',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """;
            assertThat(jdbc.update(insert, "import-valid", "owner", "space")).isEqualTo(1);
            assertThatThrownBy(() -> jdbc.update(insert, "import-foreign-owner", "missing", "space"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update(insert, "import-foreign-space", "owner", "missing"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }
}
