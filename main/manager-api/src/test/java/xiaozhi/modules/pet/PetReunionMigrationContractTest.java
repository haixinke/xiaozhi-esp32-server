package xiaozhi.modules.pet;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 重逢核销表迁移的契约测试：SQL 语义与主变更日志登记。 */
class PetReunionMigrationContractTest {

    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612171001.sql");
    private static final Path MASTER = Path.of(
            "src/main/resources/db/changelog/db.changelog-master.yaml");

    @Test
    @DisplayName("变更集已登记入主变更日志且文件名一致")
    void registeredInMasterChangelog() throws Exception {
        String master = Files.readString(MASTER);
        assertThat(master).contains("id: 202612171001");
        assertThat(master).contains("classpath:db/changelog/202612171001.sql");
    }

    @Test
    @DisplayName("建表包含所需字段与三个唯一索引，沿用 utf8mb4/InnoDB 与命名规范")
    void tableContract() throws Exception {
        String sql = Files.readString(MIGRATION);
        assertThat(sql).contains("CREATE TABLE IF NOT EXISTS `ai_pet_reunion`");
        assertThat(sql).containsIgnoringCase("`id` BIGINT NOT NULL AUTO_INCREMENT");
        assertThat(sql).contains("`user_id` BIGINT NOT NULL");
        assertThat(sql).contains("`offer_id` VARCHAR(");
        assertThat(sql).contains("`original_pet_id` VARCHAR(32)");
        assertThat(sql).contains("`new_pet_id` VARCHAR(32)");
        assertThat(sql).contains("`keeper_no` VARCHAR(32)");
        assertThat(sql).contains("`request_fingerprint` VARCHAR(");
        assertThat(sql).contains("`create_date` DATETIME");
        assertThat(sql).contains("UNIQUE KEY `uk_ai_pet_reunion_user_id` (`user_id`)");
        assertThat(sql).contains("UNIQUE KEY `uk_ai_pet_reunion_offer_id` (`offer_id`)");
        assertThat(sql).contains("UNIQUE KEY `uk_ai_pet_reunion_keeper_no` (`keeper_no`)");
        assertThat(sql).contains("ENGINE=InnoDB").contains("utf8mb4");
    }
}
