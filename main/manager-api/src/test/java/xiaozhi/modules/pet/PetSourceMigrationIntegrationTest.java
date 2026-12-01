package xiaozhi.modules.pet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在真实 MySQL 兼容库上验证「历史邀请码宠物来源迁移」：将全部 ai_pet.source=INVITE_CODE
 * 行（含已逻辑删除）改写为 FREE，并同步更新列注释。
 *
 * <p>直接执行迁移 SQL 文件，不加载 Spring Boot 上下文。默认连接本地 OceanBase
 * (MySQL 兼容模式，端口 2881)，主机与账号可用环境变量 DB_HOST / DB_USER / DB_PASSWORD 覆盖。
 * 使用独立测试库 {@code egg_pet_source_migration_test}，严禁指向开发库 egg_database。
 *
 * <p>测试先按 202610021000 之后（source 列已存在、含 NOT NULL 约束）的表结构建 ai_pet，
 * 写入覆盖 INVITE_CODE / FREE / NFC / DEVICE_BIRTH 各来源、含已删除行的存量数据，
 * 再执行迁移 SQL，验证只有 INVITE_CODE 被改写、其他来源及其他业务列保持原值。
 */
class PetSourceMigrationIntegrationTest {

    /** 测试专用库：本类会清空表数据，严禁指向开发库 */
    private static final String TEST_DATABASE = "egg_pet_source_migration_test";

    private static final String DB_HOST = System.getenv().getOrDefault("DB_HOST", "127.0.0.1");

    // 与 DB_HOST 同一约定：账号默认本地开发值，可用环境变量覆盖，避免把环境密码写死进仓库
    private static final String DB_USER = System.getenv().getOrDefault("DB_USER", "root");

    private static final String DB_PASSWORD = System.getenv().getOrDefault("DB_PASSWORD", "123456");

    /** 待验证的迁移 SQL（本任务的产出物） */
    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/changelog/202612011000.sql");

    private static Connection connection;
    private static JdbcTemplate jdbc;

    /** 迁移前写入的基准行（id → 期望的 source），用于断言迁移只改写 INVITE_CODE */
    private static final Map<String, String> EXPECTED_AFTER = Map.of(
            "pet-invite-active", "FREE",       // 未删除的邀请码宠物 → FREE
            "pet-invite-deleted", "FREE",      // 已删除的邀请码宠物同样迁移（含已删除行是验收点）
            "pet-free", "FREE",                // 已是 FREE 的宠物不受影响
            "pet-nfc", "NFC",                  // NFC 宠物保持原值
            "pet-device-birth", "DEVICE_BIRTH" // 设备出生保持原值
    );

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

        // 按迁移前 schema 建 ai_pet：source 列结构沿用 202610021000（INVITE_CODE 时代的注释），
        // 模拟线上升级现场；本测试库与开发库隔离，已存在则先清表重建，保证从旧现场升级。
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS ai_pet");
            stmt.execute("CREATE TABLE `ai_pet` (" +
                    "`id` VARCHAR(32) NOT NULL COMMENT '宠物唯一标识'," +
                    "`user_id` BIGINT NOT NULL COMMENT '归属用户ID'," +
                    "`device_id` VARCHAR(32) NOT NULL COMMENT '关联设备ID'," +
                    "`prototype` VARCHAR(32) NOT NULL COMMENT '原型(锦鲤/玉兔)'," +
                    "`nickname` VARCHAR(50) NULL COMMENT '昵称'," +
                    "`birth_date` DATETIME NOT NULL COMMENT '出生日期时间'," +
                    "`source` VARCHAR(32) NOT NULL COMMENT '创建来源: INVITE_CODE-邀请码(激活码)领养, NFC-NFC触碰领取, DEVICE_BIRTH-设备出生'," +
                    "`deleted_at` BIGINT NOT NULL DEFAULT 0 COMMENT '逻辑删除时间戳(epoch毫秒): 0=未删除, >0=已删除'," +
                    "`creator` BIGINT NULL COMMENT '创建者'," +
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
    @DisplayName("迁移将全部 INVITE_CODE 改写为 FREE，含已逻辑删除行")
    void migrationConvertsInviteCodeToFreeIncludingDeletedRows() {
        for (Map.Entry<String, String> entry : EXPECTED_AFTER.entrySet()) {
            String actual = jdbc.queryForObject(
                    "select source from ai_pet where id = ?", String.class, entry.getKey());
            assertThat(actual)
                    .as("宠物 %s 的 source", entry.getKey())
                    .isEqualTo(entry.getValue());
        }
    }

    @Test
    @DisplayName("迁移后 ai_pet 中不再存在 INVITE_CODE 行")
    void noInviteCodeRowsRemainAfterMigration() {
        Integer count = jdbc.queryForObject(
                "select count(*) from ai_pet where source = 'INVITE_CODE'", Integer.class);
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("迁移保留宠物的归属、原型、删除状态等业务列原值")
    void migrationPreservesBusinessColumns() {
        // 逐行核对 user_id / prototype / deleted_at 在迁移前后保持一致
        var rows = jdbc.queryForList(
                "select id, user_id, prototype, deleted_at, nickname from ai_pet order by id");
        assertThat(rows).hasSize(EXPECTED_AFTER.size());

        // 已删除的邀请码宠物：删除时间戳不被清零、昵称不动
        Map<String, Object> deleted = rows.stream()
                .filter(r -> "pet-invite-deleted".equals(r.get("ID")))
                .findFirst().orElseThrow();
        assertThat(((Number) deleted.get("DELETED_AT")).longValue()).isGreaterThan(0L);
        assertThat(deleted.get("NICKNAME")).isEqualTo("已删除的邀请宠");
        assertThat(deleted.get("PROTOTYPE")).isEqualTo("玉兔");
        assertThat(((Number) deleted.get("USER_ID")).longValue()).isEqualTo(1002L);

        // 未删除的邀请码宠物：deleted_at 仍为 0
        Map<String, Object> active = rows.stream()
                .filter(r -> "pet-invite-active".equals(r.get("ID")))
                .findFirst().orElseThrow();
        assertThat(((Number) active.get("DELETED_AT")).longValue()).isEqualTo(0L);
        assertThat(active.get("NICKNAME")).isEqualTo("存量邀请宠");
        assertThat(active.get("PROTOTYPE")).isEqualTo("锦鲤");
        assertThat(((Number) active.get("USER_ID")).longValue()).isEqualTo(1001L);
    }

    @Test
    @DisplayName("迁移更新 source 列注释：移除 INVITE_CODE 取值、新增 FREE 取值")
    void migrationUpdatesSourceColumnComment() throws Exception {
        // 通过 information_schema 读取列注释，验证字段说明已同步
        String comment;
        try (var rs = connection.getMetaData().getColumns(
                connection.getCatalog(), null, "ai_pet", "source")) {
            assertThat(rs.next()).isTrue();
            comment = rs.getString("REMARKS");
        }
        assertThat(comment).contains("FREE");
        assertThat(comment).doesNotContain("INVITE_CODE");
        // 其他取值仍在注释中
        assertThat(comment).contains("NFC");
        assertThat(comment).contains("DEVICE_BIRTH");
    }

    /** 写入迁移前存量数据：覆盖四种来源，含一条已逻辑删除的 INVITE_CODE 行。 */
    private static void seedPreMigrationRows() {
        insertPet("pet-invite-active", 1001L, "锦鲤", "INVITE_CODE", 0L, "存量邀请宠");
        insertPet("pet-invite-deleted", 1002L, "玉兔", "INVITE_CODE", 1700000000000L, "已删除的邀请宠");
        insertPet("pet-free", 1003L, "锦鲤", "FREE", 0L, "新免费领取");
        insertPet("pet-nfc", 1004L, "玉兔", "NFC", 0L, "NFC 领取");
        insertPet("pet-device-birth", 1005L, "锦鲤", "DEVICE_BIRTH", 0L, "设备出生");
    }

    private static void insertPet(String id, Long userId, String prototype, String source,
                                  long deletedAt, String nickname) {
        jdbc.update("insert into ai_pet " +
                        "(id, user_id, device_id, prototype, nickname, birth_date, source, deleted_at, creator, create_date) " +
                        "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, userId, "device-" + id, prototype, nickname, new Date(), source,
                deletedAt, 1L, new Date());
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
