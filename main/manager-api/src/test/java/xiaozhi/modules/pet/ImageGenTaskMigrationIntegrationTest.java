package xiaozhi.modules.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import liquibase.integration.spring.SpringLiquibase;

/**
 * 验证 ai_image_task 场景/幂等迁移：全新库完整 Liquibase 建表，以及含存量任务与在途任务的升级库。
 */
@Testcontainers
class ImageGenTaskMigrationIntegrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test
    @DisplayName("全新库：完整 Liquibase 迁移后新列与唯一索引存在，历史默认 portrait")
    void freshDatabase_appliesFullChangelog() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        Map<String, Object> scene = column(jdbc, "scene");
        assertThat(scene.get("IS_NULLABLE")).isEqualTo("NO");
        assertThat(scene.get("COLUMN_DEFAULT")).isEqualTo("portrait");
        assertThat(column(jdbc, "request_id").get("IS_NULLABLE")).isEqualTo("YES");
        assertThat(column(jdbc, "template_version").get("IS_NULLABLE")).isEqualTo("YES");
        assertThat(column(jdbc, "failure_code").get("IS_NULLABLE")).isEqualTo("YES");
        assertThat(indexNames(jdbc)).contains("uk_image_task_user_request", "idx_user_create", "idx_photo_trace",
                "idx_result_trace", "idx_status_create");

        jdbc.update("INSERT INTO ai_image_task (id, user_id, pet_id, photo_url, ip_image_url, caption, status) "
                + "VALUES (1, 1001, 'pet-1', 'u', 'ip', '', 'PENDING')");
        assertThat(jdbc.queryForObject("SELECT scene FROM ai_image_task WHERE id = 1", String.class))
                .isEqualTo("portrait");
    }

    @Test
    @DisplayName("升级库：保留存量成功与在途任务，默认 portrait、空请求标识多条合法、旧模板为空")
    void upgradeDatabase_preservesLegacyTasks() {
        DriverManagerDataSource dataSource = dataSource();
        // 先执行迁移前的原始建表 SQL 并写入存量任务，再执行本次增量迁移
        new ResourceDatabasePopulator(new ClassPathResource("db/changelog/202609171200.sql")).execute(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO ai_image_task (id, user_id, pet_id, photo_url, ip_image_url, caption, status, "
                + "result_url, counted, create_date) VALUES (10, 1001, 'pet-1', 'p', 'ip', '文案', 'SUCCEEDED', "
                + "'r', 1, '2026-12-01 10:00:00')");
        jdbc.update("INSERT INTO ai_image_task (id, user_id, pet_id, photo_url, ip_image_url, caption, status, "
                + "create_date) VALUES (11, 1001, 'pet-1', 'p2', 'ip', '', 'PENDING', '2026-12-01 11:00:00')");

        new ResourceDatabasePopulator(new ClassPathResource("db/changelog/202612171002.sql"),
                new ClassPathResource("db/changelog/202612291600.sql")).execute(dataSource);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, scene, request_id, template_version, failure_code, status, counted FROM ai_image_task ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("scene")).isEqualTo("portrait");
            assertThat(row.get("failure_code")).isNull();
            assertThat(row.get("request_id")).isNull();
            assertThat(row.get("template_version")).isNull();
        });
        assertThat(rows.get(0).get("status")).isEqualTo("SUCCEEDED");
        assertThat(((Number) rows.get(0).get("counted")).intValue()).isEqualTo(1);
        assertThat(rows.get(1).get("status")).isEqualTo("PENDING");

        // 新增唯一索引：同账号同 requestId 唯一，空 requestId 允许多条
        jdbc.update("UPDATE ai_image_task SET request_id = NULL WHERE id = 11");
        jdbc.update("INSERT INTO ai_image_task (id, user_id, pet_id, photo_url, ip_image_url, caption, status) "
                + "VALUES (12, 1001, 'pet-1', 'p3', 'ip', '', 'PENDING')");
        jdbc.update("UPDATE ai_image_task SET request_id = 'same-req' WHERE id = 10");
        // 同账号同 requestId 冲突
        assertThatThrownBy(() -> jdbc.update("UPDATE ai_image_task SET request_id = 'same-req' WHERE id = 12"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        // 不同账号可复用同一 requestId；同账号不同 requestId 可并存
        jdbc.update("INSERT INTO ai_image_task (id, user_id, pet_id, photo_url, ip_image_url, caption, status, "
                + "request_id) VALUES (13, 1002, 'pet-2', 'p4', 'ip', '', 'PENDING', 'same-req')");
        jdbc.update("UPDATE ai_image_task SET request_id = 'other-req' WHERE id = 12");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_image_task WHERE request_id IS NOT NULL",
                Integer.class)).isEqualTo(3);
    }

    private Map<String, Object> column(JdbcTemplate jdbc, String name) {
        return jdbc.queryForMap("SELECT IS_NULLABLE, COLUMN_DEFAULT FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'ai_image_task' AND column_name = ?", name);
    }

    private List<String> indexNames(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT DISTINCT index_name FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = 'ai_image_task'", String.class);
    }

    private DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    private void migrate(DriverManagerDataSource dataSource) throws Exception {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
        liquibase.afterPropertiesSet();
    }
}
