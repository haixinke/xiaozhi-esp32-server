package xiaozhi.modules.pet;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pdc.nfc.support.MySqlContainerSupport;
import xiaozhi.modules.pet.config.PetReunionProperties;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.service.impl.PetReunionServiceImpl;
import xiaozhi.modules.pet.vo.PetReunionVO;

/** 真实 MySQL 上验证重逢资格只读查询、不新增核销记录与已核销夹具读证。 */
@SpringJUnitConfig(PetReunionQueryIntegrationTest.TestConfig.class)
@DisplayName("重逢资格查询真实库集成测试")
class PetReunionQueryIntegrationTest extends MySqlContainerSupport {

    @Autowired private DataSource dataSource;
    @Autowired private PetReunionService reunionService;
    @Autowired private PetReunionProperties properties;

    private static boolean schemaReady;

    @BeforeAll
    static void messages() {
        MessageSourceMockSupport.install();
    }

    @BeforeEach
    void setUpSchema() throws Exception {
        if (!schemaReady) {
            // 用完整 Liquibase 主链路建 schema，保证查询测试与生产表结构一致。
            liquibase.integration.spring.SpringLiquibase liquibase =
                    new liquibase.integration.spring.SpringLiquibase();
            liquibase.setDataSource(dataSource);
            liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
            liquibase.afterPropertiesSet();
            schemaReady = true;
        }
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM ai_pet_reunion");
        jdbc.update("DELETE FROM ai_pet");
        properties.setEnabled(true);
        properties.setCutoffTime("2026-12-01T00:00:00+08:00");
    }

    private void insertPet(JdbcTemplate jdbc, String id, long userId, String source,
                           String hatchStatus, LocalDateTime createdAtShanghai, long deletedAt) {
        insertPet(jdbc, id, userId, "锦鲤", source, hatchStatus, createdAtShanghai, deletedAt);
    }

    private void insertPet(JdbcTemplate jdbc, String id, long userId, String prototype, String source,
                           String hatchStatus, LocalDateTime createdAtShanghai, long deletedAt) {
        jdbc.update("INSERT INTO ai_pet (id, user_id, device_id, prototype, source, hatch_status, "
                        + "deleted_at, create_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, userId, "dev-" + id, prototype, source, hatchStatus, deletedAt,
                createdAtShanghai == null ? null
                        : Timestamp.from(createdAtShanghai.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant()));
    }

    @Test
    @DisplayName("可参与账号查询返回资格且重复查询不写入 ai_pet_reunion")
    void eligibleQueryDoesNotWrite() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        insertPet(jdbc, "pet-old", 1001L, "FREE", "HATCHED",
                LocalDateTime.of(2026, 11, 30, 23, 59, 59), 0L);

        PetReunionVO first = reunionService.getReunion(1001L);
        PetReunionVO second = reunionService.getReunion(1001L);

        assertThat(first.getOffer()).isNotNull();
        assertThat(first.getOffer().getKind()).isEqualTo("virtual");
        assertThat(first.getOffer().getPetId()).isEqualTo("pet-old");
        assertThat(first.getOffer().getCardNo()).isNull();
        assertThat(second.getOffer().getOfferId()).isEqualTo(first.getOffer().getOfferId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_reunion", Integer.class)).isZero();
        assertThat(reunionService.verifyOfferId(1001L, first.getOffer().getOfferId()).petId())
                .isEqualTo("pet-old");
    }

    @Test
    @DisplayName("已核销夹具读证且不再发资格，新宠物不可见时不返回 newPetId")
    void redeemedFixtureReadsCardNo() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO ai_pet_reunion (user_id, offer_id, original_pet_id, new_pet_id, "
                        + "keeper_no, request_fingerprint, create_date) VALUES (1002, 'r1.x', 'pet-old', "
                        + "'pet-new', '000042', 'fp', NOW())");
        insertPet(jdbc, "pet-new", 1002L, "FREE", "HATCHED",
                LocalDateTime.of(2026, 12, 2, 0, 0), 0L);

        PetReunionVO vo = reunionService.getReunion(1002L);
        assertThat(vo.getOffer()).isNull();
        assertThat(vo.getCardNo()).isEqualTo("000042");
        assertThat(vo.getNewPetId()).isEqualTo("pet-new");

        jdbc.update("UPDATE ai_pet SET deleted_at = 1700000000000 WHERE id = 'pet-new'");
        PetReunionVO afterDelete = reunionService.getReunion(1002L);
        assertThat(afterDelete.getCardNo()).isEqualTo("000042");
        assertThat(afterDelete.getNewPetId()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_reunion", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("恰好截止、未破壳与多宠在真实库中不发资格")
    void ineligibleInRealDatabase() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        insertPet(jdbc, "pet-equal", 1003L, "FREE", "HATCHED",
                LocalDateTime.of(2026, 12, 1, 0, 0), 0L);
        assertThat(reunionService.getReunion(1003L).getOffer()).isNull();

        insertPet(jdbc, "pet-egg", 1004L, "FREE", "EGG",
                LocalDateTime.of(2026, 11, 1, 0, 0), 0L);
        assertThat(reunionService.getReunion(1004L).getOffer()).isNull();

        insertPet(jdbc, "pet-a", 1005L, "FREE", "HATCHED",
                LocalDateTime.of(2026, 11, 1, 0, 0), 0L);
        insertPet(jdbc, "pet-b", 1005L, "玉兔", "NFC", "HATCHED",
                LocalDateTime.of(2026, 11, 1, 0, 0), 0L);
        assertThat(reunionService.getReunion(1005L).getOffer()).isNull();
    }

    @Configuration
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration.class})
    @MapperScan("xiaozhi.modules.pet.dao")
    static class TestConfig {
        @Bean
        PetReunionProperties petReunionProperties() {
            return new PetReunionProperties();
        }

        @Bean
        PetReunionService petReunionService(xiaozhi.modules.pet.dao.PetDao petDao,
                                            xiaozhi.modules.pet.dao.PetReunionDao petReunionDao,
                                            PetReunionProperties properties) {
            return new PetReunionServiceImpl(petDao, petReunionDao, properties);
        }
    }
}
