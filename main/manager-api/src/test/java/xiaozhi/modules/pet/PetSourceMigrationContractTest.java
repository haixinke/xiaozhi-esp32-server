package xiaozhi.modules.pet;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 历史邀请码宠物来源迁移的契约测试：迁移 SQL 已登记入主变更日志，且变更内容
 * 包含全部 INVITE_CODE 行的更新（含已删除行）和 source 列注释的同步。
 *
 * <p>不启动 Spring 上下文，纯文件级契约校验；与 {@link PetSourceMigrationIntegrationTest}
 * 的真实数据库验证互补：前者保证语义正确，本测试保证变更已挂进 Liquibase 主链路。
 */
class PetSourceMigrationContractTest {

    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612011000.sql");
    private static final Path MASTER = Path.of(
            "src/main/resources/db/changelog/db.changelog-master.yaml");

    @Test
    @DisplayName("迁移 SQL 已登记入主变更日志")
    void migrationIsRegisteredInMasterChangelog() throws Exception {
        String master = Files.readString(MASTER);
        assertThat(master).contains("id: 202612011000");
        assertThat(master).contains("db/changelog/202612011000.sql");
    }

    @Test
    @DisplayName("迁移 SQL 覆盖全部 INVITE_CODE 行（含已逻辑删除）并同步更新列注释")
    void migrationUpdatesAllInviteCodeRowsAndColumnComment() throws Exception {
        String sql = Files.readString(MIGRATION);

        // 必须 UPDATE 而非 DELETE：原始数据保留，仅改写 source 字段
        assertThat(sql).containsIgnoringCase("UPDATE `ai_pet`");
        // 改写目标是 INVITE_CODE → FREE
        assertThat(sql).contains("'INVITE_CODE'");
        assertThat(sql).contains("'FREE'");
        // 关键约束：不能带 deleted_at 过滤，否则已删除的邀请码宠物会漏迁
        assertThat(sql).doesNotContainIgnoringCase("deleted_at = 0");
        assertThat(sql).doesNotContainIgnoringCase("deleted_at=0");

        // 列注释同步：去掉 INVITE_CODE 取值说明，新增 FREE
        assertThat(sql).containsIgnoringCase("MODIFY COLUMN `source`");
        assertThat(sql).contains("FREE-免费领取");
    }
}
