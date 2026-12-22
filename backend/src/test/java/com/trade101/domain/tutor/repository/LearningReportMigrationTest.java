package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

class LearningReportMigrationTest {
    private static final String INSERT_REPORT = """
            INSERT INTO learning_reports
                (member_id, last_completion_id, last_quiz_attempt_id, format_version, evaluation, narrative, generated_at)
            VALUES (?, ?, ?, 1, '{}', '{}', NOW(6))
            """;

    @Test
    @DisplayName("V10 이력을 보존하고 리포트 컬럼과 인덱스를 설계대로 만든다")
    void migrate_preservesHistoryAndCreatesSchema_existingV10() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("10").load().migrate();
            var jdbc = new JdbcTemplate(source);
            insertHistory(jdbc);

            // when
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            flyway.validate();

            // then
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempts", Integer.class)).isOne();
            assertThat(columns(jdbc, "learning_reports")).containsExactly(
                    "id/bigint/NO", "member_id/bigint/NO", "last_completion_id/bigint/NO",
                    "last_quiz_attempt_id/bigint/YES", "format_version/int/NO", "evaluation/json/NO",
                    "narrative/json/NO", "generated_at/datetime(6)/NO");
            assertThat(columns(jdbc, "learning_report_generations")).containsExactly(
                    "member_id/bigint/NO", "started_at/datetime(6)/NO");
            assertThat(indexes(jdbc, "learning_reports")).containsExactlyInAnyOrder(
                    "PRIMARY/0/1/id", "uq_learning_reports_member/0/1/member_id",
                    "fk_learning_reports_last_completion/1/1/last_completion_id",
                    "fk_learning_reports_last_quiz_attempt/1/1/last_quiz_attempt_id");
            assertThat(indexes(jdbc, "learning_report_generations")).containsExactly("PRIMARY/0/1/member_id");
            assertThat(foreignKeys(jdbc, "learning_reports")).containsExactlyInAnyOrder(
                    "fk_learning_reports_member/member_id/members/id/NO ACTION/NO ACTION",
                    "fk_learning_reports_last_completion/last_completion_id/tutorial_completions/id/NO ACTION/NO ACTION",
                    "fk_learning_reports_last_quiz_attempt/last_quiz_attempt_id/quiz_attempts/id/NO ACTION/NO ACTION");
            assertThat(foreignKeys(jdbc, "learning_report_generations")).containsExactly(
                    "fk_learning_report_generations_member/member_id/members/id/NO ACTION/NO ACTION");
            for (String table : new String[]{"learning_reports", "learning_report_generations"}) {
                assertThat(jdbc.<String>queryForObject("SHOW CREATE TABLE " + table,
                        (rs, row) -> rs.getString(2))).contains("ENGINE=InnoDB", "utf8mb4_0900_bin");
            }
        }
    }

    @Test
    @DisplayName("빈 DB에서도 회원당 한 행과 참조 무결성 및 필수 컬럼을 강제한다")
    void migrate_enforcesConstraints_emptyDatabase() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);

            // when
            Flyway.configure().dataSource(source).load().migrate();
            insertHistory(jdbc);
            jdbc.update(INSERT_REPORT, 1, 1, null);
            jdbc.update("INSERT INTO learning_report_generations VALUES (1, NOW(6))");

            // then
            assertThat(jdbc.queryForObject("SELECT last_quiz_attempt_id FROM learning_reports", Long.class)).isNull();
            assertRejected(jdbc, INSERT_REPORT, 1, 1, 1);
            assertRejected(jdbc, "INSERT INTO learning_report_generations VALUES (1, NOW(6))");
            assertRejected(jdbc, INSERT_REPORT, 999, 1, null);
            assertRejected(jdbc, INSERT_REPORT, 2, 999, null);
            assertRejected(jdbc, INSERT_REPORT, 2, 1, 999);
            assertRejected(jdbc, "INSERT INTO learning_report_generations VALUES (999, NOW(6))");
            for (String column : new String[]{"member_id", "last_completion_id", "format_version",
                    "evaluation", "narrative", "generated_at"}) {
                assertRejected(jdbc, "UPDATE learning_reports SET " + column + " = NULL");
            }
            assertRejected(jdbc, "UPDATE learning_report_generations SET started_at = NULL");
            assertRejected(jdbc, "UPDATE learning_report_generations SET member_id = NULL");
            jdbc.update("UPDATE learning_reports SET last_quiz_attempt_id = 1");
            assertRejected(jdbc, "DELETE FROM quiz_attempts WHERE id = 1");
            assertRejected(jdbc, "DELETE FROM tutorial_completions WHERE id = 1");
            assertRejected(jdbc, "DELETE FROM members WHERE id = 1");
        }
    }

    private java.util.List<String> columns(JdbcTemplate jdbc, String table) {
        return jdbc.query("""
                SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION
                """, (rs, row) -> rs.getString(1) + "/" + rs.getString(2) + "/" + rs.getString(3), table);
    }

    private java.util.List<String> indexes(JdbcTemplate jdbc, String table) {
        return jdbc.query("SHOW INDEX FROM " + table, (rs, row) -> rs.getString("Key_name") + "/"
                + rs.getInt("Non_unique") + "/" + rs.getInt("Seq_in_index") + "/" + rs.getString("Column_name"));
    }

    private java.util.List<String> foreignKeys(JdbcTemplate jdbc, String table) {
        return jdbc.query("""
                SELECT k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME,
                       r.DELETE_RULE, r.UPDATE_RULE
                FROM information_schema.KEY_COLUMN_USAGE k
                JOIN information_schema.REFERENTIAL_CONSTRAINTS r
                  ON k.CONSTRAINT_SCHEMA = r.CONSTRAINT_SCHEMA AND k.CONSTRAINT_NAME = r.CONSTRAINT_NAME
                WHERE k.TABLE_SCHEMA = DATABASE() AND k.TABLE_NAME = ?
                """, (rs, row) -> rs.getString(1) + "/" + rs.getString(2) + "/" + rs.getString(3)
                + "/" + rs.getString(4) + "/" + rs.getString(5) + "/" + rs.getString(6), table);
    }

    private void insertHistory(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO members (id, email_delivery, email_lookup) VALUES (1, 'a@test.com', 'a@test.com'), (2, 'b@test.com', 'b@test.com')");
        jdbc.update("INSERT INTO tutorial_completions VALUES (1, 1, 't25', 1, 1, NOW())");
        jdbc.update("INSERT INTO quiz_attempts VALUES (1, 1, 1, 't25', 1, 1, true, NOW())");
    }

    private void assertRejected(JdbcTemplate jdbc, String sql, Object... values) {
        assertThatThrownBy(() -> jdbc.update(sql, values)).isInstanceOf(DataAccessException.class);
    }
}
