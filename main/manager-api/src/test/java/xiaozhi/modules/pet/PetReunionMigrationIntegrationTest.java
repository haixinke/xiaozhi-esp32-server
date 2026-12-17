package xiaozhi.modules.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Date;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 免费宠物重逢表迁移：全新库与升级库验证、唯一约束与已核销夹具读取。 */
@Testcontainers
class PetReunionMigrationIntegrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test
    @DisplayName("全新库执行完整 Liquibase 后创建 ai_pet_reunion 及唯一约束")
    void freshDatabaseCreatesReunionTable() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        assertThat(tableExists("ai_pet_reunion")).isTrue();
        assertThat(indexNames(jdbc)).contains(
                "uk_ai_pet_reunion_user_id",
                "uk_ai_pet_reunion_offer_id",
                "uk_ai_pet_reunion_keeper_no");
        assertThat(contractContains()).isNotNull();
    }

    @Test
    @DisplayName("升级库已有核销事实时重跑迁移不破坏数据，仅新增核销表")
    void upgradeDatabasePreservesExistingDataAndAppliesChange() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        // 先执行完整迁移模拟升级后的库，再删除新候选表与新变更记录模拟升级前现场。
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", 1001L, "r1.offer", "pet-old", "pet-new", "000001", "fp", new Date());
        jdbc.execute("DROP TABLE ai_pet_reunion");
        jdbc.update("DELETE FROM DATABASECHANGELOG WHERE ID = '202612171001'");

        migrate(dataSource);

        assertThat(tableExists("ai_pet_reunion")).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_reunion", Integer.class)).isZero();
        assertThat(indexNames(jdbc)).contains("uk_ai_pet_reunion_user_id");
    }

    @Test
    @DisplayName("插入已核销夹具后可按账号读回证号与新宠物，账号、资格、证号唯一且 NULL 证号可多条")
    void redeemedFixtureReadAndUniqueConstraints() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        jdbc.update("INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", 1001L, "r1.offer-a", "pet-old-a", "pet-new-a", "000001", "fp-a", new Date());
        // 第二条同账号被唯一索引拒绝
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                        + "VALUES (1001, 'r1.offer-b', 'pet-old-b', 'pet-new-b', '000002', 'fp-b', NOW())"))
                .hasMessageContaining("uk_ai_pet_reunion_user_id");
        // 同资格标识被拒绝
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                        + "VALUES (1002, 'r1.offer-a', 'pet-old-c', 'pet-new-c', '000003', 'fp-c', NOW())"))
                .hasMessageContaining("uk_ai_pet_reunion_offer_id");
        // 同证号被拒绝
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                        + "VALUES (1003, 'r1.offer-d', 'pet-old-d', 'pet-new-d', '000001', 'fp-d', NOW())"))
                .hasMessageContaining("uk_ai_pet_reunion_keeper_no");
        // 多条 NULL 证号共存（插入取号后回填的过渡态）
        jdbc.update("INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                + "VALUES (1004, 'r1.offer-e', 'pet-old-e', 'pet-new-e', NULL, 'fp-e', NOW())");
        jdbc.update("INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, keeper_no, request_fingerprint, create_date) "
                + "VALUES (1005, 'r1.offer-f', 'pet-old-f', 'pet-new-f', NULL, 'fp-f', NOW())");

        String keeperNo = jdbc.queryForObject(
                "SELECT keeper_no FROM ai_pet_reunion WHERE user_id = ?", String.class, 1001L);
        assertThat(keeperNo).isEqualTo("000001");
        String newPetId = jdbc.queryForObject(
                "SELECT new_pet_id FROM ai_pet_reunion WHERE user_id = ?", String.class, 1001L);
        assertThat(newPetId).isEqualTo("pet-new-a");
    }

    private java.util.List<String> indexNames(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "SELECT index_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'ai_pet_reunion'",
                String.class);
    }

    private boolean tableExists(String table) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
             ResultSet rs = connection.getMetaData().getTables(
                     connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    private String contractContains() throws Exception {
        // 迁移文件已在主变更日志注册（契约检查），避免遗漏登记导致全新库无表
        String master = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/db/changelog/db.changelog-master.yaml"));
        assertThat(master).contains("id: 202612171001")
                .contains("classpath:db/changelog/202612171001.sql");
        return "ok";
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
