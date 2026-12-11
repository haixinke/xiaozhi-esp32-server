package xiaozhi.modules.pet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import liquibase.integration.spring.SpringLiquibase;

/** 在 MySQL 8.0 验证空库建表和已有收藏卡迁移。 */
@Testcontainers
class PetCollectionCardMigrationIntegrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0.36");

    @Test
    void bootstrapsEmptyDatabaseWithFullLengthImageUrl() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String insert = "INSERT INTO ai_pet_collection_card (id, pet_id, image_url) VALUES (?, ?, ?)";
        String host = "https://example.invalid/";
        String url = host + "图".repeat(1024 - host.length());
        jdbc.update(insert, "card-1", "pet-1", url);

        migrate(dataSource);
        assertEquals(url, jdbc.queryForObject(
                "SELECT image_url FROM ai_pet_collection_card WHERE id = ?", String.class, "card-1"));
        assertEquals(0, oldIndexCount(jdbc));
    }

    @Test
    void dropsLegacyUniqueIndexAndPreservesImportedCards() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // MySQL 无法建旧全长索引，用同名短索引模拟仍有旧索引的导入库。
        jdbc.execute("CREATE UNIQUE INDEX uk_pet_card_image ON ai_pet_collection_card (pet_id, image_url(700))");
        jdbc.update("DELETE FROM DATABASECHANGELOG WHERE ID IN ('202612111337', '202612111338')");

        String insert = "INSERT INTO ai_pet_collection_card (id, pet_id, image_url) VALUES (?, ?, ?)";
        String url = "https://example.invalid/旧收藏卡";
        jdbc.update(insert, "imported-card", "imported-pet", url);

        migrate(dataSource);

        assertEquals(url, jdbc.queryForObject("SELECT image_url FROM ai_pet_collection_card WHERE id = ?",
                String.class, "imported-card"));
        assertEquals(0, oldIndexCount(jdbc));
    }

    private int oldIndexCount(JdbcTemplate jdbc) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'ai_pet_collection_card'
                  AND index_name = 'uk_pet_card_image'
                """, Integer.class);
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
