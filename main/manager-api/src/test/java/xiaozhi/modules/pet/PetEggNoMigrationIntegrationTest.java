package xiaozhi.modules.pet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Date;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 在真实 MySQL 兼容库上验证「NFC 蛋宝宝编号」迁移：为 ai_pet 增加可空 egg_no
 * 与唯一约束，并建立全局序列表 pdc_egg_no_sequence（种子 next_no=1）。
 *
 * <p>直接执行迁移 SQL 文件，不加载 Spring Boot 上下文。默认连接本地 OceanBase
 * (MySQL 兼容模式，端口 2881)，主机与账号可用环境变量覆盖。
 * 使用独立测试库 {@code egg_pet_egg_no_migration_test}，严禁指向开发库 egg_database。
 *
 * <p>测试先按迁移前 schema 建 ai_pet 并写入覆盖历史 NFC / 免费 / 设备出生 / 已删除
 * 宠物的存量数据，再执行迁移，验证旧记录 egg_no 全为 NULL、序列从 1 起步，
 * 且唯一约束只约束非空编号（多个 NULL 不冲突）。
 */
class PetEggNoMigrationIntegrationTest {

    /** 测试专用库：本类会清空表数据，严禁指向开发库 */
    private static final String TEST_DATABASE = "egg_pet_egg_no_migration_test";

    private static final String DB_HOST = System.getenv().getOrDefault("DB_HOST", "127.0.0.1");
    private static final String DB_USER = System.getenv().getOrDefault("DB_USER", "root");
    private static final String DB_PASSWORD = System.getenv().getOrDefault("DB_PASSWORD", "123456");

    /** 待验证的迁移 SQL（本任务的产出物） */
    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612041000.sql");

    private static Connection connection;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void setUp() throws Exception {
        try (Connection bootstrap = DriverManager.getConnection(
                "jdbc:mysql://" + DB_HOST + ":2881/?useSSL=false&allowPublicKeyRetrieval=true",
                DB_USER, DB_PASSWORD);
             Statement stmt = bootstrap.createStatement()) {
            stmt.execute("CREATE DATABASE IF NOT EXISTS " + TEST_DATABASE);
        }
        connection = DriverManager.getConnection(
                "jdbc:mysql://" + DB_HOST + ":2881/" + TEST_DATABASE + "?useUnicode=true" +
                "&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai" +
                "&nullCatalogMeansCurrent=true&useSSL=false&allowPublicKeyRetrieval=true",
                DB_USER, DB_PASSWORD);

        // 按迁移前 schema 建 ai_pet（无 egg_no 列），模拟线上升级现场
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS ai_pet");
            stmt.execute("CREATE TABLE `ai_pet` (" +
                    "`id` VARCHAR(32) NOT NULL COMMENT '宠物唯一标识'," +
                    "`user_id` BIGINT NOT NULL COMMENT '归属用户ID'," +
                    "`prototype` VARCHAR(32) NOT NULL COMMENT '原型(锦鲤/玉兔)'," +
                    "`source` VARCHAR(32) NOT NULL COMMENT '创建来源: FREE-免费领取, NFC-NFC触碰领取, DEVICE_BIRTH-设备出生'," +
                    "`deleted_at` BIGINT NOT NULL DEFAULT 0 COMMENT '逻辑删除时间戳(epoch毫秒): 0=未删除, >0=已删除'," +
                    "`create_date` DATETIME NULL COMMENT '创建时间'," +
                    "PRIMARY KEY (`id`)" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI宠物表'");
        }

        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        seedPreMigrationRows();
        executeMigration();
    }

    @AfterAll
    static void closeConnection() throws Exception {
        if (connection != null) {
            connection.close();
        }
    }

    @Test
    @DisplayName("迁移后历史记录 egg_no 全为 NULL（历史 NFC/免费/设备出生/已删除均不补号）")
    void existingRowsKeepNullEggNo() {
        // 按种子的 4 条历史记录逐个核对 egg_no 保持 NULL；
        // 不依赖全表计数，避免与唯一约束用例的写入相互影响（用例执行顺序不固定）。
        for (String id : new String[]{"pet-nfc-hist", "pet-free", "pet-device-birth", "pet-nfc-deleted"}) {
            Object eggNo = jdbc.queryForObject(
                    "select egg_no from ai_pet where id = ?", Object.class, id);
            assertThat(eggNo).as("历史宠物 %s 的 egg_no 应为 NULL", id).isNull();
        }
    }

    @Test
    @DisplayName("全局序列从 1 起步")
    void sequenceStartsAtOne() {
        Integer nextNo = jdbc.queryForObject(
                "select next_no from pdc_egg_no_sequence where id = 1", Integer.class);
        assertThat(nextNo).isEqualTo(1);
    }

    @Test
    @DisplayName("egg_no 唯一约束只约束非空值：重复编号被拒绝，多个 NULL 共存")
    void uniqueKeyConstrainsOnlyNonNullEggNo() {
        // 用独立测试行避免与种子行/其他用例相互影响：两个非空相同编号必撞唯一键
        jdbc.update("insert into ai_pet (id, user_id, prototype, source, deleted_at, create_date) " +
                        "values ('uq-a', 9001, '锦鲤', 'NFC', 0, ?)", new Date());
        jdbc.update("insert into ai_pet (id, user_id, prototype, source, deleted_at, create_date) " +
                        "values ('uq-b', 9002, '玉兔', 'NFC', 0, ?)", new Date());
        jdbc.update("update ai_pet set egg_no = 100 where id = 'uq-a'");
        // 多个 NULL 不冲突（uq-b 仍为 NULL 已成立）；非空重复编号被拒绝
        assertThatThrownBy(() ->
                jdbc.update("update ai_pet set egg_no = 100 where id = 'uq-b'"))
                .hasMessageContaining("Duplicate");
    }

    /** 写入迁移前存量数据：覆盖历史 NFC、免费、设备出生、已删除宠物。 */
    private static void seedPreMigrationRows() {
        insertPet("pet-nfc-hist", 1001L, "锦鲤", "NFC", 0L);
        insertPet("pet-free", 1002L, "玉兔", "FREE", 0L);
        insertPet("pet-device-birth", 1003L, "锦鲤", "DEVICE_BIRTH", 0L);
        insertPet("pet-nfc-deleted", 1004L, "玉兔", "NFC", 1700000000000L);
    }

    private static void insertPet(String id, Long userId, String prototype, String source, long deletedAt) {
        jdbc.update("insert into ai_pet (id, user_id, prototype, source, deleted_at, create_date) " +
                        "values (?, ?, ?, ?, ?, ?)",
                id, userId, prototype, source, deletedAt, new Date());
    }

    private static void executeMigration() throws Exception {
        String sql = Files.readString(MIGRATION);
        try (Statement stmt = connection.createStatement()) {
            for (String statement : sql.split(";")) {
                String trimmed = statement.trim();
                if (!trimmed.isEmpty()) {
                    stmt.execute(trimmed);
                }
            }
        }
    }
}
