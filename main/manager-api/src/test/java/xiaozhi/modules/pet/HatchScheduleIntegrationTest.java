package xiaozhi.modules.pet;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pdc.nfc.support.MySqlContainerSupport;
import xiaozhi.modules.pet.dto.HatchActionDTO;
import xiaozhi.modules.pet.service.HatchActionService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.vo.HatchActionResultVO;
import xiaozhi.modules.pet.vo.PetVO;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig(HatchScheduleIntegrationTest.Config.class)
class HatchScheduleIntegrationTest extends MySqlContainerSupport {
    @Configuration(proxyBeanMethods = false)
    @Import(PetReunionRedeemIntegrationTest.TestConfig.class)
    static class Config {}

    @Autowired private DataSource dataSource;
    @Autowired private PetService pets;
    @Autowired private HatchActionService actions;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void init(@Autowired DataSource dataSource) throws Exception {
        MessageSourceMockSupport.install();
        jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource);
    }

    private static void migrate(DataSource dataSource) throws Exception {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
        liquibase.afterPropertiesSet();
    }

    private String adopt(long user) {
        jdbc.update("INSERT INTO sys_user (id, username) VALUES (?, ?)", user, "hatch-" + user);
        return pets.adopt(user, null).getId();
    }

    private HatchActionResultVO complete(long user, String id, String type) {
        HatchActionDTO dto = new HatchActionDTO();
        dto.setType(type);
        if ("NICKNAME".equals(type)) {
            dto.setPayload(Map.of("nickname", "小圆"));
        }
        return actions.recordHatchAction(user, id, dto);
    }

    private void assertHours(long user, String id, int hours) {
        PetVO pet = pets.getById(user, id);
        assertThat(pet.getExpectedHatchTime().getTime() - pet.getHatchStartTime().getTime())
                .isEqualTo(hours * 3600_000L);
        assertThat(pet.getAcceleratedMinutes()).isEqualTo((120 - hours) * 60);
    }

    @Test
    void dailyLimitIsAtomicAndResetsByShanghaiDate() throws Exception {
        long user = 61001L;
        String id = adopt(user);
        assertHours(user, id, 120);
        complete(user, id, "NICKNAME");
        complete(user, id, "DOODLE");
        List<Callable<Integer>> tasks = List.of("CUDDLE", "WISH", "LESSON").stream()
                .<Callable<Integer>>map(type -> () -> complete(user, id, type).getAddedMinutes()).toList();
        try (var pool = Executors.newFixedThreadPool(3)) {
            var results = pool.invokeAll(tasks);
            assertThat(List.of(results.get(0).get(), results.get(1).get(), results.get(2).get()))
                    .containsExactlyInAnyOrder(420, 420, 0);
        }
        assertHours(user, id, 88);
        assertThat(actions.listByPetId(user, id)).hasSize(5);
        assertThat(complete(user, id, "LESSON").isAlreadyDone()).isTrue();

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        for (int daysAgo : List.of(2, 1)) {
            jdbc.update("UPDATE ai_pet_hatch_action SET action_date=? WHERE pet_id=? AND action_date=?",
                    today.minusDays(daysAgo), id, today);
            assertThat(complete(user, id, "WISH").getAddedMinutes()).isEqualTo(420);
            assertThat(complete(user, id, "LESSON").getAddedMinutes()).isEqualTo(420);
        }
        assertHours(user, id, 60);
        assertThat(complete(user, id, "CUDDLE").getAddedMinutes()).isZero();
        assertThatThrownBy(() -> pets.hatch(user, id)).isInstanceOfSatisfying(RenException.class,
                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PET_HATCH_TIME_NOT_REACHED));
    }

    @Test
    void migrationAppliesTheSameRewardsOnlyToActiveEggs() throws Exception {
        long user = 61002L;
        String id = adopt(user);
        String untouched = adopt(61003L);
        String silent = adopt(61004L);
        jdbc.update("UPDATE ai_pet SET expected_hatch_time=DATE_ADD(hatch_start_time, INTERVAL 24 HOUR) "
                + "WHERE id IN (?,?,?)", id, untouched, silent);
        jdbc.update("UPDATE ai_pet SET hatch_status='HATCHED' WHERE id=?", untouched);
        for (int day = 1; day <= 5; day++) {
            for (String type : List.of("CUDDLE", "WISH", "LESSON")) {
                jdbc.update("INSERT INTO ai_pet_hatch_action (pet_id,action_type,action_date,accelerated_minutes) "
                        + "VALUES (?,?,?,120)", id, type, LocalDate.of(2026, 12, day));
            }
        }
        assertThat(jdbc.update("DELETE FROM DATABASECHANGELOG WHERE ID = '202612171003'")).isEqualTo(1);
        migrate(dataSource);
        assertHours(user, id, 60);
        assertHours(61004L, silent, 120);
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(HOUR,hatch_start_time,expected_hatch_time) "
                + "FROM ai_pet WHERE id=?", Integer.class, untouched)).isEqualTo(24);
        assertThat(jdbc.queryForList("SELECT accelerated_minutes FROM ai_pet_hatch_action WHERE pet_id=? ORDER BY id",
                Integer.class, id)).containsExactly(420, 420, 0, 420, 420, 0, 420, 420, 0, 420, 420, 0, 240, 0, 0);
    }
}
