package xiaozhi.modules.pet;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ai_pet_encounter 变更集契约测试：SQL 已登记并包含唯一约束与必需字段。
 */
class PetEncounterMigrationContractTest {

    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612171000.sql");
    private static final Path MASTER = Path.of(
            "src/main/resources/db/changelog/db.changelog-master.yaml");

    @Test
    @DisplayName("迁移 SQL 已登记入主变更日志")
    void migrationIsRegisteredInMasterChangelog() throws Exception {
        String master = Files.readString(MASTER);
        assertThat(master).contains("id: 202612171000");
        assertThat(master).contains("db/changelog/202612171000.sql");
    }

    @Test
    @DisplayName("迁移 SQL 建 ai_pet_encounter 并以唯一键约束每只宠物最多一条")
    void migrationDefinesEncounterTableAndUniquePet() throws Exception {
        String sql = Files.readString(MIGRATION);
        assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS `ai_pet_encounter`");
        assertThat(sql).containsIgnoringCase("UNIQUE KEY `uk_ai_pet_encounter_pet_id` (`pet_id`)");
        for (String column : new String[]{"`user_id` BIGINT", "`pet_id` VARCHAR(32)", "`egg_index` INT",
                "`egg_asset_key` VARCHAR(64)", "`gift_type`", "`trait`", "`beats`", "`met_at`", "`collected`",
                "`create_date`"}) {
            assertThat(sql).contains(column);
        }
    }
}
