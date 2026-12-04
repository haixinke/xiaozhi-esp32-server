package xiaozhi.modules.pet;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NFC 蛋宝宝编号迁移的契约测试：迁移 SQL 已登记入主变更日志，且包含
 * ai_pet.egg_no 可空列、唯一约束，以及全局序列表 pdc_egg_no_sequence 的建表与种子。
 *
 * <p>不启动 Spring 上下文，纯文件级契约校验；与真实库升级验证互补。
 */
class PetEggNoMigrationContractTest {

    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612041000.sql");
    private static final Path MASTER = Path.of(
            "src/main/resources/db/changelog/db.changelog-master.yaml");

    @Test
    @DisplayName("迁移 SQL 已登记入主变更日志")
    void migrationIsRegisteredInMasterChangelog() throws Exception {
        String master = Files.readString(MASTER);
        assertThat(master).contains("id: 202612041000");
        assertThat(master).contains("db/changelog/202612041000.sql");
    }

    @Test
    @DisplayName("迁移 SQL 新增可空 egg_no 列、唯一约束与全局序列表")
    void migrationAddsEggNoColumnUniqueKeyAndSequence() throws Exception {
        String sql = Files.readString(MIGRATION);

        // ai_pet 新增可空 egg_no（历史记录保持 NULL，故必须是 NULL 而非 NOT NULL）
        assertThat(sql).containsIgnoringCase("ADD COLUMN `egg_no` INT NULL");
        // 唯一约束兜底：非空 egg_no 全局唯一
        assertThat(sql).containsIgnoringCase("UNIQUE KEY `uk_ai_pet_egg_no`");
        // 全局序列表：单行计数（IF NOT EXISTS 保证测试库/重复执行幂等）
        assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS `pdc_egg_no_sequence`");
        assertThat(sql).contains("`next_no` INT NOT NULL");
        // 序列从 1 起步：首次成功领取取到 1
        assertThat(sql).containsIgnoringCase(
                "INSERT IGNORE INTO `pdc_egg_no_sequence` (`id`, `next_no`) VALUES (1, 1)");
        // 编号语义注释：仅 NFC 成功领取分配
        assertThat(sql).containsIgnoringCase("only assigned on successful NFC claim");
    }
}
