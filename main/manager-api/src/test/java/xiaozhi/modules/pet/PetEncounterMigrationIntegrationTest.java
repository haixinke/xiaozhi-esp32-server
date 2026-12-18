package xiaozhi.modules.pet;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 在隔离 MySQL 8 上验证 ai_pet_encounter 变更集：全新库建表、存量库升级与唯一约束。
 */
@Testcontainers
@DisplayName("ai_pet_encounter 迁移集成测试（D01）")
class PetEncounterMigrationIntegrationTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("xiaozhi_encounter_migration_test")
            .withUsername("test")
            .withPassword("test");

    private DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    }

    private void migrate(DriverManagerDataSource dataSource) throws Exception {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
        liquibase.afterPropertiesSet();
    }

    @Test
    @DisplayName("全新库：完整变更日志创建 ai_pet_encounter，每只宠物唯一")
    void freshDatabaseCreatesEncounterTable() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ai_pet_encounter'",
                Integer.class);
        assertThat(tableCount).isEqualTo(1);

        String insert = "INSERT INTO ai_pet_encounter " +
                "(user_id, pet_id, egg_index, egg_asset_key, gift_type, trait, beats, met_at, collected, create_date) " +
                "VALUES (1001, ?, ?, ?, ?, ?, ?, NOW(), 1, NOW())";
        jdbc.update(insert, "pet-1", 6, "egg-6", "music", "活泼", "[0,240]");
        assertThatThrownBy(() -> jdbc.update(insert, "pet-1", 0, "egg-0", "shell", "温柔", "[]"))
                .hasMessageContaining("Duplicate");
        // 不同宠物可各有一条
        jdbc.update(insert, "pet-2", 0, "egg-0", "shell", "温柔", "[]");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_encounter", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("升级库：回退到变更集前并保留历史宠物数据，重新升级后历史行不丢、新表可用")
    void upgradeDatabasePreservesExistingPets() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // 模拟升级前现场：移除新变更集执行记录与表，保留既有宠物数据
        jdbc.execute("DROP TABLE IF EXISTS ai_pet_encounter");
        jdbc.update("DELETE FROM DATABASECHANGELOG WHERE ID = '202612171000'");
        jdbc.update("INSERT INTO ai_pet (id, user_id, nickname, prototype, source, hatch_status, " +
                "hatch_start_time, expected_hatch_time, accelerated_minutes, deleted_at, create_date) " +
                "VALUES ('pet-legacy', 1001, '老蛋', '锦鲤', 'FREE', 'HATCHED', NOW(), NOW(), 0, 0, NOW())");

        migrate(dataSource);

        Integer legacyCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_pet WHERE id = 'pet-legacy' AND nickname = '老蛋'", Integer.class);
        assertThat(legacyCount).isEqualTo(1);
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ai_pet_encounter'",
                Integer.class);
        assertThat(tableCount).isEqualTo(1);
        // 存量宠物没有相遇记录，不补虚构数据
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_encounter", Integer.class)).isZero();
    }
}
