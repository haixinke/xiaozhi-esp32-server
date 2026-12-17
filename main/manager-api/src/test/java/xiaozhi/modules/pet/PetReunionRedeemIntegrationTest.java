package xiaozhi.modules.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;

import liquibase.integration.spring.SpringLiquibase;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.agent.dao.AiAgentChatHistoryDao;
import xiaozhi.modules.agent.service.AgentService;
import xiaozhi.modules.dailynote.service.CompanionDaysService;
import xiaozhi.modules.device.dao.DeviceDao;
import xiaozhi.modules.llm.service.LLMService;
import xiaozhi.modules.pdc.nfc.config.PdcNfcProperties;
import xiaozhi.modules.pdc.nfc.constant.PdcNfcAssetStatus;
import xiaozhi.modules.pdc.nfc.crypto.ClaimRefProtection;
import xiaozhi.modules.pdc.nfc.dao.PdcNfcAssetDao;
import xiaozhi.modules.pdc.nfc.dao.PdcNfcBatchDao;
import xiaozhi.modules.pdc.nfc.dao.PdcNfcClaimRecordDao;
import xiaozhi.modules.pdc.nfc.entity.PdcNfcAssetEntity;
import xiaozhi.modules.pdc.nfc.entity.PdcNfcBatchEntity;
import xiaozhi.modules.pdc.nfc.entity.PdcNfcClaimRecordEntity;
import xiaozhi.modules.pdc.nfc.service.PdcNfcClaimRateLimiter;
import xiaozhi.modules.pdc.nfc.service.PdcNfcClaimService;
import xiaozhi.modules.pdc.nfc.service.PdcNfcManualWriteService;
import xiaozhi.modules.pdc.nfc.service.impl.PdcNfcClaimServiceImpl;
import xiaozhi.modules.pdc.nfc.support.MySqlContainerSupport;
import xiaozhi.modules.pdc.nfc.vo.PdcNfcClaimResultVO;
import xiaozhi.modules.pet.config.PetAvatarProperties;
import xiaozhi.modules.pet.config.PetCollectionCardProperties;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.config.PetEggAssetsProperties;
import xiaozhi.modules.pet.config.NaturalLessonPolicy;
import xiaozhi.modules.pet.config.PetReunionProperties;
import xiaozhi.modules.pet.config.PetSceneProperties;
import xiaozhi.modules.pet.dao.HatchActionDao;
import xiaozhi.modules.pet.dao.MemoryDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.PetEncounterDao;
import xiaozhi.modules.pet.dao.PetReunionDao;
import xiaozhi.modules.pet.dao.PdcEggNoSequenceDao;
import xiaozhi.modules.pet.dao.UserProfileDao;
import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.dto.PetReunionRedeemDTO;
import xiaozhi.modules.pet.entity.HatchActionEntity;
import xiaozhi.modules.pet.entity.PetEncounterEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.service.HatchActionService;
import xiaozhi.modules.pet.service.PetCollectionCardService;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.service.impl.HatchActionServiceImpl;
import xiaozhi.modules.pet.service.impl.PetAdoptionModule;
import xiaozhi.modules.pet.service.impl.PetEncounterServiceImpl;
import xiaozhi.modules.pet.service.impl.PetReunionServiceImpl;
import xiaozhi.modules.pet.service.impl.PetServiceImpl;
import xiaozhi.modules.pet.vo.HatchActionResultVO;
import xiaozhi.modules.pet.vo.PetReunionRedeemVO;
import xiaozhi.modules.pet.vo.PetReunionVO;
import xiaozhi.modules.pet.vo.PetVO;
import xiaozhi.modules.wechat.service.WechatPhoneGate;

/**
 * 重逢核销真实 MySQL 事务集成测试：单事务替换、重放/冲突、故障注入整笔回滚、
 * 并发双签/NFC/普通领取交错、跨账号隔离与静态开关/截止时间复验。
 */
@SpringJUnitConfig(PetReunionRedeemIntegrationTest.TestConfig.class)
@DisplayName("重逢核销真实事务集成测试")
class PetReunionRedeemIntegrationTest extends MySqlContainerSupport {

    private static final long CUTOFF_BEFORE = 1L;
    private static final String CUTOFF = "2026-12-01T00:00:00+08:00";
    private static final String VALID_CLAIM_REF = "abcdefghij1234567890_-";
    private static final String CLAIM_HASH = "f".repeat(64);

    private static boolean schemaInitialized = false;

    @Autowired private DataSource dataSource;
    @Autowired private PetService petService;
    @Autowired private PetReunionService reunionService;
    @Autowired private PetReunionProperties properties;
    @Autowired private PetDao petDao;
    @Autowired private PetReunionDao reunionDao;
    @Autowired private PetEncounterDao encounterDao;
    @Autowired private PetAdoptionModule adoptionModule;
    @Autowired private PdcNfcAssetDao assetDao;
    @Autowired private PdcNfcClaimRecordDao claimRecordDao;
    @Autowired private PdcNfcClaimService nfcClaimService;
    @Autowired private HatchActionService hatchActionService;
    @Autowired private DataSource dataSourceRef;

    private JdbcTemplate jdbc;

    @BeforeAll
    static void messages() {
        MessageSourceMockSupport.install();
    }

    @BeforeEach
    void setUpSchema() throws Exception {
        jdbc = new JdbcTemplate(dataSourceRef);
        if (!schemaInitialized) {
            SpringLiquibase liquibase = new SpringLiquibase();
            liquibase.setDataSource(dataSource);
            liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
            liquibase.afterPropertiesSet();
            schemaInitialized = true;
        }
        dropTestTriggers();
        jdbc.update("DELETE FROM ai_pet_encounter");
        jdbc.update("DELETE FROM ai_pet_reunion");
        jdbc.update("DELETE FROM ai_pet");
        jdbc.update("DELETE FROM pdc_nfc_claim_record");
        jdbc.update("DELETE FROM pdc_nfc_asset");
        jdbc.update("DELETE FROM pdc_nfc_batch");
        jdbc.update("DELETE FROM ai_pet_hatch_action");
        jdbc.update("UPDATE pdc_egg_no_sequence SET next_no = 1 WHERE id = 1");
        properties.setEnabled(true);
        properties.setCutoffTime(CUTOFF);
    }

    private void dropTestTriggers() {
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_after_delete");
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_after_egg");
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_after_encounter");
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_after_reunion_insert");
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_after_reunion_backfill");
    }

    private void insertEligiblePet(String id, long userId) {
        insertEligiblePet(id, userId, "锦鲤");
    }

    private void ensureUser(long userId) {
        jdbc.update("INSERT IGNORE INTO sys_user (id, username) VALUES (?, ?)", userId, "user-" + userId);
    }

    private void insertEligiblePet(String id, long userId, String prototype) {
        ensureUser(userId);
        jdbc.update("INSERT INTO ai_pet (id, user_id, device_id, prototype, source, hatch_status, "
                        + "hatch_start_time, expected_hatch_time, accelerated_minutes, deleted_at, create_date) "
                        + "VALUES (?, ?, ?, ?, 'FREE', 'HATCHED', ?, ?, 0, 0, ?)",
                id, userId, "dev-" + id, prototype,
                new Date(System.currentTimeMillis() - 3600_000L),
                new Date(System.currentTimeMillis() + 86400_000L),
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.of(2026, 11, 1, 0, 0)));
    }

    private PetReunionRedeemDTO redeemDto(String offerId, int index, String gift, String trait, List<Object> beats) {
        PetReunionRedeemDTO dto = new PetReunionRedeemDTO();
        dto.setOfferId(offerId);
        dto.setIndex(index);
        PetEncounterDTO encounter = new PetEncounterDTO();
        encounter.setGift(gift);
        encounter.setTrait(trait);
        encounter.setBeats(beats);
        dto.setEncounter(encounter);
        return dto;
    }

    private String offerFor(long userId) {
        PetReunionVO vo = reunionService.getReunion(userId);
        assertThat(vo.getOffer()).isNotNull();
        return vo.getOffer().getOfferId();
    }

    private void insertActiveAsset(String prototype) {
        PdcNfcAssetEntity asset = new PdcNfcAssetEntity();
        asset.setId(9001L);
        asset.setAssetNo("A-9001");
        asset.setBatchId(1L);
        asset.setItemNo("900001");
        asset.setSkuCode("SKU-RABBIT");
        asset.setPrototype(prototype);
        asset.setWechatSn("SN-9001");
        asset.setClaimRefHash(CLAIM_HASH);
        asset.setClaimRefHashVersion("v1");
        asset.setClaimRefKeyVersion("v1");
        asset.setClaimRefNonce(new byte[12]);
        asset.setClaimRefCiphertext(new byte[32]);
        asset.setSchemeSha256("c".repeat(64));
        asset.setStatus(PdcNfcAssetStatus.ACTIVE.name());
        asset.setVersion(1);
        asset.setCreateDate(new Date());
        assetDao.insert(asset);
    }

    private void insertBatch() {
        PdcNfcBatchEntity batch = new PdcNfcBatchEntity();
        batch.setId(1L);
        batch.setBatchNo("B-901");
        batch.setProductTypeId(1L);
        batch.setSkuCode("SKU-RABBIT");
        batch.setPrototype("玉兔");
        batch.setPlannedQuantity(100);
        batch.setStatus("ON_SALE");
        batch.setCreateDate(new Date());
        jdbc.update("DELETE FROM pdc_nfc_batch");
        jdbc.update("INSERT IGNORE INTO pdc_nfc_batch (id, batch_no, product_type_id, sku_code, prototype, "
                        + "planned_quantity, status, create_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                batch.getId(), batch.getBatchNo(), batch.getProductTypeId(), batch.getSkuCode(),
                batch.getPrototype(), batch.getPlannedQuantity(), batch.getStatus(), batch.getCreateDate());
    }

    private long activePetCount(long userId) {
        return petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId).eq("deleted_at", 0));
    }

    private PetEntity onlyActivePet(long userId) {
        List<PetEntity> pets = petDao.selectList(new QueryWrapper<PetEntity>()
                .eq("user_id", userId).eq("deleted_at", 0));
        assertThat(pets).hasSize(1);
        return pets.get(0);
    }

    @Test
    @DisplayName("R03 首次核销：新免费蛋、原宠逻辑删除、相遇与核销证号各一份，无 NFC 资产/编号变动")
    void redeemReplacesFreePetAndIssuesCard() {
        long userId = 1001L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);

        PetReunionRedeemVO result = reunionService.redeem(userId,
                redeemDto(offerId, 6, "music", "慢热", List.of(0, 300)));

        assertThat(result.getCardNo()).matches("\\d{6,}");
        PetVO pet = result.getPet();
        assertThat(pet).isNotNull();
        assertThat(pet.getId()).isNotEqualTo("pet-old");
        assertThat(pet.getHatchStatus()).isEqualTo("EGG");
        assertThat(pet.getAcceleratedMinutes()).isZero();
        assertThat(pet.getEggNo()).isNull();
        assertThat(pet.getSource()).isEqualTo("FREE");
        assertThat(pet.getHatchStartTime()).isNotNull();
        assertThat(pet.getExpectedHatchTime().getTime() - pet.getHatchStartTime().getTime())
                .isEqualTo(24L * 60 * 60 * 1000);
        assertThat(pet.getEggAssetKey()).isEqualTo("egg-6");
        assertThat(pet.getEncounter()).isNotNull();
        assertThat(pet.getEncounter().getEggIndex()).isEqualTo(6);
        assertThat(pet.getEncounter().getGift()).isEqualTo("music");
        assertThat(pet.getEncounter().getTrait()).isEqualTo("慢热");
        assertThat(pet.getEncounter().getBeats()).containsExactly(0, 300);
        assertThat(pet.getEncounter().getCollected()).isTrue();
        assertThat(pet.getEncounter().getMetAt()).isNotNull();
        assertThat(pet.getEncounter().getNickname()).isEmpty();
        assertThat(pet.getEncounter().getCardNo()).isEqualTo(result.getCardNo());

        PetEntity oldPet = petDao.selectById("pet-old");
        assertThat(oldPet.getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId)).isEqualTo(1);
        PetEntity newPet = onlyActivePet(userId);
        assertThat(newPet.getId()).isEqualTo(pet.getId());
        assertThat(newPet.getId()).isNotEqualTo("pet-old");

        PetReunionEntity record = reunionDao.selectOne(new QueryWrapper<PetReunionEntity>()
                .eq("user_id", userId));
        assertThat(record).isNotNull();
        assertThat(record.getOfferId()).isEqualTo(offerId);
        assertThat(record.getOriginalPetId()).isEqualTo("pet-old");
        assertThat(record.getNewPetId()).isEqualTo(newPet.getId());
        assertThat(record.getKeeperNo()).isEqualTo(result.getCardNo());
        assertThat(record.getRequestFingerprint()).hasSize(64);
        assertThat(record.getCreateDate()).isNotNull();

        PetEncounterEntity encounter = encounterDao.selectOne(new QueryWrapper<PetEncounterEntity>()
                .eq("pet_id", newPet.getId()));
        assertThat(encounter).isNotNull();
        assertThat(encounter.getEggAssetKey()).isEqualTo("egg-6");
        assertThat(encounter.getCollected()).isTrue();
        // 无 NFC 资产/编号/领取记录变动
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pdc_nfc_claim_record", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pdc_nfc_asset", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT next_no FROM pdc_egg_no_sequence WHERE id = 1", Integer.class))
                .isEqualTo(1);

        // 列表/详情回读 cardNo 与相遇信息
        List<PetVO> list = petService.listByUserId(userId);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getId()).isEqualTo(newPet.getId());
        assertThat(list.get(0).getEncounter().getCardNo()).isEqualTo(result.getCardNo());
        assertThat(list.get(0).getEggAssetKey()).isEqualTo("egg-6");
        assertThat(petService.getById(userId, newPet.getId()).getEncounter().getCardNo())
                .isEqualTo(result.getCardNo());
    }

    @Test
    @DisplayName("R05 重放：同请求返回同证号同宠，不改建蛋；变更载荷报 10231；跨账号 10230；已删除新宠 10232")
    void replayConflictCrossAccountAndDeletedNewPet() {
        long userId = 1002L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemDTO first = redeemDto(offerId, 2, "crayon", "好奇", List.of(0, 240));
        PetReunionRedeemVO firstResult = reunionService.redeem(userId, first);

        PetReunionRedeemVO replay = reunionService.redeem(userId,
                redeemDto(offerId, 2, "crayon", "好奇", List.of(0, 240)));
        assertThat(replay.getCardNo()).isEqualTo(firstResult.getCardNo());
        assertThat(replay.getPet().getId()).isEqualTo(firstResult.getPet().getId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_reunion", Integer.class)).isEqualTo(1);
        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId))).isEqualTo(2);

        // 载荷冲突：同账号同资格不同选蛋编号或不同节拍顺序
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 3, "crayon", "好奇", List.of(0, 240))), ErrorCode.REUNION_CONFLICT);
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 2, "crayon", "好奇", List.of(0, 250))), ErrorCode.REUNION_CONFLICT);
        assertThat(reunionDao.selectOne(new QueryWrapper<PetReunionEntity>().eq("user_id", userId))
                .getRequestFingerprint()).isNotBlank();

        // 跨账号重放：不能获得任何原账号数据或证号
        insertEligiblePet("pet-other", 2002L);
        assertCode(() -> reunionService.redeem(2002L,
                redeemDto(offerId, 2, "crayon", "好奇", List.of(0, 240))), ErrorCode.REUNION_OFFER_INVALID);
        assertThat(reunionDao.selectOne(new QueryWrapper<PetReunionEntity>().eq("user_id", 2002L))).isNull();

        // 新宠已删除后重放：10232，证号仍可查，不再建蛋
        PetEntity newPet = petDao.selectById(firstResult.getPet().getId());
        newPet.setDeletedAt(System.currentTimeMillis());
        petDao.updateById(newPet);
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 2, "crayon", "好奇", List.of(0, 240))), ErrorCode.REUNION_PET_UNAVAILABLE);
        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId))).isEqualTo(2);
        PetReunionVO query = reunionService.getReunion(userId);
        assertThat(query.getOffer()).isNull();
        assertThat(query.getCardNo()).isEqualTo(firstResult.getCardNo());
        assertThat(query.getNewPetId()).isNull();
    }

    @Test
    @DisplayName("R05 已破壳新宠重放返回当前状态；开关关闭后已核销重放仍可用")
    void replayAfterHatchAndSwitchOff() {
        long userId = 1003L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemDTO dto = redeemDto(offerId, 0, "shell", "温柔", null);
        PetReunionRedeemVO first = reunionService.redeem(userId, dto);

        PetEntity newPet = petDao.selectById(first.getPet().getId());
        newPet.setHatchStatus("HATCHED");
        newPet.setNickname("小锦");
        petDao.updateById(newPet);

        properties.setEnabled(false);
        PetReunionVO query = reunionService.getReunion(userId);
        assertThat(query.getOffer()).isNull();
        assertThat(query.getCardNo()).isEqualTo(first.getCardNo());
        assertThat(query.getNewPetId()).isEqualTo(newPet.getId());

        PetReunionRedeemVO replay = reunionService.redeem(userId, dto);
        assertThat(replay.getCardNo()).isEqualTo(first.getCardNo());
        assertThat(replay.getPet().getId()).isEqualTo(newPet.getId());
        assertThat(replay.getPet().getHatchStatus()).isEqualTo("HATCHED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_reunion WHERE user_id = ?",
                Integer.class, userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("E01 非法参数：越界编号/无效礼物/节拍错误/缺失参数返回 10233，不产生新宠或核销记录")
    void invalidEncounterRejectedWithoutWrite() {
        long userId = 1004L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);

        List<PetReunionRedeemDTO> invalid = List.of(
                redeemDto(offerId, 7, "music", "活泼", null),
                redeemDto(offerId, -1, "music", "活泼", null),
                redeemDto(offerId, 0, "doll", "活泼", null),
                redeemDto(offerId, 0, "music", "暴躁", null),
                redeemDto(offerId, 0, "music", "活泼", List.of(1, 200)),
                redeemDto(offerId, 0, "music", "活泼", List.of(0, 6001)),
                redeemDto(offerId, 0, "music", "活泼", List.of(0, 500, 400)));
        for (PetReunionRedeemDTO dto : invalid) {
            assertCode(() -> reunionService.redeem(userId, dto), ErrorCode.PET_ENCOUNTER_INVALID);
        }
        // 缺失 offerId / 空请求
        assertCode(() -> reunionService.redeem(userId, redeemDto(null, 0, "music", "活泼", null)),
                ErrorCode.REUNION_OFFER_INVALID);
        assertCode(() -> reunionService.redeem(userId, null), ErrorCode.PET_ENCOUNTER_INVALID);
        assertThat(petDao.selectById("pet-old").getDeletedAt()).isZero();
        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId))).isEqualTo(1);
        assertThat(reunionDao.selectCount(new QueryWrapper<>())).isZero();
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Test
    @DisplayName("10230：无资格/来源不符/已换宠/资格与原宠物绑定不符/开关关闭/截止时间非法均不自动转普通领取")
    void invalidOfferCannotFallbackToNormalAdopt() {
        long userId = 1005L;
        insertEligiblePet("pet-nfc", userId, "玉兔");
        jdbc.update("UPDATE ai_pet SET source = 'NFC' WHERE id = 'pet-nfc'");
        assertCode(() -> reunionService.redeem(userId,
                redeemDto("r1.whatever.sig", 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);

        // 正常资格：先关闭开关
        jdbc.update("UPDATE ai_pet SET source = 'FREE' WHERE id = 'pet-nfc'");
        String offerId = offerFor(userId);
        properties.setEnabled(false);
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);
        assertThat(petDao.selectById("pet-nfc").getDeletedAt()).isZero();

        // 截止时间非法
        properties.setEnabled(true);
        properties.setCutoffTime("not-a-time");
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);

        // 截止时间被修改导致旧 offer 失效
        properties.setCutoffTime(CUTOFF);
        properties.setCutoffTime("2026-12-02T00:00:00+08:00");
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);
        properties.setCutoffTime(CUTOFF);

        // 已换宠：旧资格失效
        String validOffer = offerFor(userId);
        jdbc.update("UPDATE ai_pet SET deleted_at = ? WHERE id = 'pet-nfc'", System.currentTimeMillis());
        insertEligiblePet("pet-replaced", userId);
        assertCode(() -> reunionService.redeem(userId,
                redeemDto(validOffer, 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);
        assertThat(petDao.selectById("pet-replaced").getDeletedAt()).isZero();
        assertThat(reunionDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Test
    @DisplayName("R04 故障注入：逻辑删除后/建蛋后/相遇写入后/发号后失败均整笔回滚，重试成功")
    void faultInjectionRollsBackWholeTransaction() {
        long userId = 1006L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemDTO dto = redeemDto(offerId, 1, "blanket", "温柔", List.of(0, 100));

        Map<String, String> triggers = Map.of(
                "test_fail_after_delete",
                "CREATE TRIGGER test_fail_after_delete AFTER UPDATE ON ai_pet FOR EACH ROW "
                        + "BEGIN IF NEW.deleted_at > 0 AND OLD.deleted_at = 0 THEN "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fail after delete'; END IF; END",
                "test_fail_after_egg",
                "CREATE TRIGGER test_fail_after_egg AFTER INSERT ON ai_pet FOR EACH ROW "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fail after egg'",
                "test_fail_after_encounter",
                "CREATE TRIGGER test_fail_after_encounter AFTER INSERT ON ai_pet_encounter FOR EACH ROW "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fail after encounter'",
                "test_fail_after_reunion_insert",
                "CREATE TRIGGER test_fail_after_reunion_insert AFTER INSERT ON ai_pet_reunion FOR EACH ROW "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fail after reunion insert'",
                "test_fail_after_reunion_backfill",
                "CREATE TRIGGER test_fail_after_reunion_backfill AFTER UPDATE ON ai_pet_reunion FOR EACH ROW "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fail after reunion backfill'");

        for (Map.Entry<String, String> entry : triggers.entrySet()) {
            dropTestTriggers();
            jdbc.execute(entry.getValue());
            try {
                assertThatThrownBy(() -> reunionService.redeem(userId, dto))
                        .isInstanceOf(RuntimeException.class);
            } finally {
                jdbc.execute("DROP TRIGGER IF EXISTS " + entry.getKey());
            }
            // 原宠仍可用、无新宠、无相遇、无核销、资格未消费
            assertThat(petDao.selectById("pet-old").getDeletedAt()).isZero();
            assertThat(activePetCount(userId)).isEqualTo(1);
            assertThat(onlyActivePet(userId).getId()).isEqualTo("pet-old");
            assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();
            assertThat(reunionDao.selectCount(new QueryWrapper<>())).isZero();
            assertThat(reunionService.getReunion(userId).getOffer()).isNotNull();
        }

        // 重试成功
        PetReunionRedeemVO result = reunionService.redeem(userId, dto);
        assertThat(result.getCardNo()).matches("\\d{6,}");
        assertThat(result.getPet().getId()).isNotEqualTo("pet-old");
        assertThat(petDao.selectById("pet-old").getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId)).isEqualTo(1);
        assertThat(reunionDao.selectCount(new QueryWrapper<>())).isEqualTo(1);
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isEqualTo(1);
    }

    @Test
    @DisplayName("R05 并发双机同请求同时核销：只核销一次，返回同号同宠")
    void concurrentSameRequestRedeemsOnce() throws Exception {
        assertThat(AopUtils.isAopProxy(reunionService)).isTrue();
        long userId = 1007L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemDTO dto = redeemDto(offerId, 5, "music", "活泼", List.of(0, 300));

        List<PetReunionRedeemVO> results = runConcurrently(2, () -> reunionService.redeem(userId, dto));
        assertThat(results).hasSize(2);
        assertThat(results.get(0).getCardNo()).isEqualTo(results.get(1).getCardNo());
        assertThat(results.get(0).getPet().getId()).isEqualTo(results.get(1).getPet().getId());
        assertThat(reunionDao.selectCount(new QueryWrapper<PetReunionEntity>().eq("user_id", userId)))
                .isEqualTo(1);
        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId))).isEqualTo(2);
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isEqualTo(1);
        assertThat(activePetCount(userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("R05 并发双机不同载荷同时核销：一次成功，另一次 10231，不覆盖")
    void concurrentDifferentPayloadConflicts() throws Exception {
        long userId = 1008L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemDTO a = redeemDto(offerId, 0, "music", "活泼", null);
        PetReunionRedeemDTO b = redeemDto(offerId, 1, "shell", "慢热", null);

        List<Object> outcomes = runConcurrentlyCollecting(2, List.of(
                () -> reunionService.redeem(userId, a),
                () -> reunionService.redeem(userId, b)));

        long successes = outcomes.stream().filter(o -> o instanceof PetReunionRedeemVO).count();
        long conflicts = outcomes.stream().filter(o -> o instanceof RenException re
                && re.getCode() == ErrorCode.REUNION_CONFLICT).count();
        assertThat(successes).isEqualTo(1);
        assertThat(conflicts).isEqualTo(1);
        assertThat(reunionDao.selectCount(new QueryWrapper<PetReunionEntity>().eq("user_id", userId)))
                .isEqualTo(1);
        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", userId))).isEqualTo(2);
    }

    @Test
    @DisplayName("R06 NFC 先完成则旧资格失效 10230，不替换 NFC 宠物、不写核销记录")
    void nfcFirstInvalidatesReunionOffer() {
        long userId = 1009L;
        insertEligiblePet("pet-free", userId);
        String offerId = offerFor(userId);
        insertBatch();
        insertActiveAsset("玉兔");

        PdcNfcClaimResultVO nfc = nfcClaimService.confirm(userId, VALID_CLAIM_REF, UUID.randomUUID());
        assertThat(nfc.claimStatus()).isEqualTo("CLAIMED");
        PetVO nfcPet = (PetVO) nfc.pet();
        assertThat(nfcPet.getSource()).isEqualTo("NFC");
        assertThat(petDao.selectById("pet-free").getDeletedAt()).isGreaterThan(0L);

        assertCode(() -> reunionService.redeem(userId,
                redeemDto(offerId, 0, "music", "活泼", null)), ErrorCode.REUNION_OFFER_INVALID);
        assertThat(activePetCount(userId)).isEqualTo(1);
        assertThat(onlyActivePet(userId).getId()).isEqualTo(nfcPet.getId());
        assertThat(reunionDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Test
    @DisplayName("R06 重逢先完成则后续 NFC 按 ADR 0007 替换新免费蛋，证号与核销事实保留")
    void reunionFirstThenNfcReplacesFreeEggKeepingCard() {
        long userId = 1010L;
        insertEligiblePet("pet-free", userId);
        String offerId = offerFor(userId);
        PetReunionRedeemVO redeemed = reunionService.redeem(userId,
                redeemDto(offerId, 4, "blanket", "好奇", List.of(0, 200)));
        String newFreeId = redeemed.getPet().getId();

        insertBatch();
        insertActiveAsset("玉兔");
        PdcNfcClaimResultVO nfc = nfcClaimService.confirm(userId, VALID_CLAIM_REF, UUID.randomUUID());
        assertThat(nfc.claimStatus()).isEqualTo("CLAIMED");
        assertThat(nfc.replacedInvitePet()).isTrue();
        PetVO nfcPet = (PetVO) nfc.pet();
        assertThat(nfcPet.getSource()).isEqualTo("NFC");

        assertThat(petDao.selectById(newFreeId).getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId)).isEqualTo(1);
        assertThat(onlyActivePet(userId).getId()).isEqualTo(nfcPet.getId());
        // 证号与核销事实保留，且不因新宠不可见泄露旧宠数据
        PetReunionVO query = reunionService.getReunion(userId);
        assertThat(query.getCardNo()).isEqualTo(redeemed.getCardNo());
        assertThat(query.getNewPetId()).isNull();
        assertThat(query.getOffer()).isNull();
        PetReunionEntity record = reunionDao.selectOne(new QueryWrapper<PetReunionEntity>()
                .eq("user_id", userId));
        assertThat(record.getKeeperNo()).isEqualTo(redeemed.getCardNo());
        assertThat(record.getNewPetId()).isEqualTo(newFreeId);
    }

    @Test
    @DisplayName("R06 并发重逢与 NFC：按提交顺序生效，最终单活跃宠物且无孤立证号")
    void concurrentReunionAndNfcStayConsistent() throws Exception {
        long userId = 1011L;
        insertEligiblePet("pet-free", userId);
        String offerId = offerFor(userId);
        insertBatch();
        insertActiveAsset("玉兔");

        List<Object> outcomes = runConcurrentlyCollecting(2, List.of(
                () -> reunionService.redeem(userId, redeemDto(offerId, 2, "music", "活泼", null)),
                () -> nfcClaimService.confirm(userId, VALID_CLAIM_REF, UUID.randomUUID())));

        long redeems = outcomes.stream().filter(o -> o instanceof PetReunionRedeemVO).count();
        long nfcs = outcomes.stream().filter(o -> o instanceof PdcNfcClaimResultVO).count();
        long invalidOffers = outcomes.stream().filter(o -> o instanceof RenException re
                && re.getCode() == ErrorCode.REUNION_OFFER_INVALID).count();
        assertThat(nfcs).isEqualTo(1);
        assertThat(redeems + invalidOffers).isEqualTo(1);
        assertThat(activePetCount(userId)).isEqualTo(1);
        assertThat(onlyActivePet(userId).getSource()).isEqualTo("NFC");
        PetReunionEntity record = reunionDao.selectOne(new QueryWrapper<PetReunionEntity>()
                .eq("user_id", userId));
        if (redeems == 1) {
            assertThat(record).isNotNull();
            assertThat(record.getKeeperNo()).isNotNull();
            PetVO winner = ((PetReunionRedeemVO) outcomes.stream()
                    .filter(o -> o instanceof PetReunionRedeemVO).findFirst().orElseThrow()).getPet();
            assertThat(record.getKeeperNo()).isNotBlank();
            assertThat(winner.getId()).isEqualTo(record.getNewPetId());
        } else {
            assertThat(record).isNull();
        }
    }

    @Test
    @DisplayName("R06 并发重逢与普通领取/主动删除：不超额、不孤立发证、旧资格不复活")
    void concurrentAdoptAndDeleteInterleavings() throws Exception {
        // 并发普通领取
        long userId = 1012L;
        insertEligiblePet("pet-old", userId);
        String offerId = offerFor(userId);
        List<Object> outcomes = runConcurrentlyCollecting(2, List.of(
                () -> reunionService.redeem(userId, redeemDto(offerId, 1, "music", "活泼", null)),
                () -> petService.adopt(userId, null)));

        long redeems = outcomes.stream().filter(o -> o instanceof PetReunionRedeemVO).count();
        long adopts = outcomes.stream().filter(o -> o instanceof PetVO).count();
        long alreadyExists = outcomes.stream().filter(o -> o instanceof RenException re
                && re.getCode() == ErrorCode.PET_ALREADY_EXISTS).count();
        long invalidOffers = outcomes.stream().filter(o -> o instanceof RenException re
                && re.getCode() == ErrorCode.REUNION_OFFER_INVALID).count();
        assertThat(activePetCount(userId)).isEqualTo(1);
        // 恰好一方成功；另一方要么被已存在拦截，要么资格因宠物已变为 EGG 失效
        assertThat(redeems + adopts).isEqualTo(1);
        assertThat(alreadyExists + invalidOffers).isEqualTo(1);
        assertThat(reunionDao.selectCount(new QueryWrapper<PetReunionEntity>().eq("user_id", userId)))
                .isEqualTo(redeems);

        // 重逢后主动删除新宠，再普通领取可成功且不复活旧宠
        long userId2 = 1013L;
        insertEligiblePet("pet-old-2", userId2);
        PetReunionRedeemVO redeemed = reunionService.redeem(userId2,
                redeemDto(offerFor(userId2), 0, "shell", "慢热", null));
        petService.deleteByUserId(userId2, redeemed.getPet().getId());
        assertThat(activePetCount(userId2)).isZero();
        PetVO adopted = petService.adopt(userId2, null);
        assertThat(adopted.getId()).isNotEqualTo("pet-old-2");
        assertThat(adopted.getId()).isNotEqualTo(redeemed.getPet().getId());
        assertThat(petDao.selectById("pet-old-2").getDeletedAt()).isGreaterThan(0L);
        assertThat(petDao.selectById(redeemed.getPet().getId()).getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId2)).isEqualTo(1);
        // 已删除新宠重放返回 10232，不重复建蛋
        assertCode(() -> reunionService.redeem(userId2,
                redeemDto(reunionDao.selectOne(new QueryWrapper<PetReunionEntity>().eq("user_id", userId2))
                        .getOfferId(), 0, "shell", "慢热", null)), ErrorCode.REUNION_PET_UNAVAILABLE);
    }

    @Test
    @DisplayName("R08 旧宠物 ID、旧设备、旧 hatch-action 不可访问；不复活原宠、不修改新宠，历史关联保留")
    void oldPetAccessIsolatedAfterReunion() {
        long userId = 1014L;
        insertEligiblePet("pet-old", userId);
        String oldDevice = "dev-old";
        jdbc.update("UPDATE ai_pet SET device_id = ?, nickname = '旧蛋' WHERE id = 'pet-old'", oldDevice);
        // 旧宠物历史动作保留
        jdbc.update("INSERT INTO ai_pet_hatch_action (pet_id, action_type, payload, action_date, "
                + "accelerated_minutes, create_date) VALUES ('pet-old', 'NICKNAME', "
                + "'{\"nickname\":\"旧名\"}', CURRENT_DATE(), 720, NOW())");
        jdbc.update("INSERT INTO ai_device (id, user_id, mac_address, board, agent_id, create_date) "
                + "VALUES (?, ?, ?, 'wechat-egg-miniprogram', ?, NOW())",
                oldDevice, userId, oldDevice, "agent-" + oldDevice);
        String offerId = offerFor(userId);
        PetReunionRedeemVO result = reunionService.redeem(userId,
                redeemDto(offerId, 3, "crayon", "好奇", List.of(0, 330)));
        String newPetId = result.getPet().getId();

        // 旧宠物 ID 的详情/更新/孵化动作/删除均按不存在
        assertCode(() -> petService.getById(userId, "pet-old"), ErrorCode.PET_NOT_FOUND);
        assertCode(() -> petService.updatePet(userId, "pet-old", "延迟页面改名"), ErrorCode.PET_NOT_FOUND);
        assertCode(() -> petService.hatch(userId, "pet-old"), ErrorCode.PET_NOT_FOUND);
        assertCode(() -> petService.deleteByUserId(userId, "pet-old"), ErrorCode.PET_NOT_FOUND);
        assertCode(() -> hatchActionService.recordHatchAction(userId, "pet-old",
                hatchActionDto("NICKNAME", "延迟动作")), ErrorCode.PET_NOT_FOUND);
        // 旧设备详情按不存在
        assertCode(() -> petService.getByDeviceId(oldDevice), ErrorCode.PET_NOT_FOUND);
        // 旧设备徽章/会话活跃判定为 false
        assertThat(petService.isDevicePetActive(oldDevice)).isFalse();

        // 原宠未复活，仍只保留逻辑删除标记；新宠未被延迟更新覆盖
        assertThat(petDao.selectById("pet-old").getDeletedAt()).isGreaterThan(0L);
        PetEntity newPet = petDao.selectById(newPetId);
        assertThat(newPet.getDeletedAt()).isZero();
        assertThat(newPet.getNickname()).isNull();
        assertThat(newPet.getAcceleratedMinutes()).isZero();
        // 历史动作保留在库，但新宠没有继承旧动作
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_hatch_action WHERE pet_id = 'pet-old'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_pet_hatch_action WHERE pet_id = ?",
                Integer.class, newPetId)).isZero();
        // 列表只返回新宠
        List<PetVO> list = petService.listByUserId(userId);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getId()).isEqualTo(newPetId);
    }

    @Test
    @DisplayName("R07 首次 NICKNAME 仅减 720 分钟，计时起点保持建蛋时刻，重复起名不再加速")
    void firstNicknameOnlyAccelerates720AndKeepsBaseline() {
        long userId = 1015L;
        insertEligiblePet("pet-old", userId);
        PetReunionRedeemVO result = reunionService.redeem(userId,
                redeemDto(offerFor(userId), 0, "music", "活泼", null));
        String newPetId = result.getPet().getId();
        PetEntity created = petDao.selectById(newPetId);
        Date hatchStart = created.getHatchStartTime();

        HatchActionResultVO first = hatchActionService.recordHatchAction(userId, newPetId,
                hatchActionDto("NICKNAME", "小锦"));
        assertThat(first.getAddedMinutes()).isEqualTo(720);
        assertThat(first.isAlreadyDone()).isFalse();
        PetEntity afterFirst = petDao.selectById(newPetId);
        assertThat(afterFirst.getAcceleratedMinutes()).isEqualTo(720);
        assertThat(afterFirst.getHatchStartTime().getTime()).isEqualTo(hatchStart.getTime());
        assertThat(afterFirst.getExpectedHatchTime().getTime())
                .isEqualTo(hatchStart.getTime() + 24L * 60 * 60 * 1000 - 720L * 60 * 1000);
        assertThat(afterFirst.getNickname()).isEqualTo("小锦");

        HatchActionResultVO second = hatchActionService.recordHatchAction(userId, newPetId,
                hatchActionDto("NICKNAME", "小锦"));
        assertThat(second.getAddedMinutes()).isZero();
        assertThat(second.isAlreadyDone()).isTrue();
        PetEntity afterSecond = petDao.selectById(newPetId);
        assertThat(afterSecond.getAcceleratedMinutes()).isEqualTo(720);
        assertThat(afterSecond.getExpectedHatchTime().getTime())
                .isEqualTo(afterFirst.getExpectedHatchTime().getTime());
        // 回读认领书昵称来自首次 NICKNAME 动作
        assertThat(petService.getById(userId, newPetId).getEncounter().getNickname())
                .isEqualTo("小锦");
        assertThat(petService.getById(userId, newPetId).getEncounter().getCardNo())
                .isEqualTo(result.getCardNo());
    }

    @Test
    @DisplayName("R09 改名/删除新宠/关闭开关后重新查询：证号不变、认领书隐藏已删除、不再发资格")
    void cardNoPersistsAcrossRenameDeleteAndSwitch() {
        long userId = 1016L;
        insertEligiblePet("pet-old", userId);
        PetReunionRedeemVO result = reunionService.redeem(userId,
                redeemDto(offerFor(userId), 6, "blanket", "温柔", List.of(0, 100, 500)));

        petService.updatePet(userId, result.getPet().getId(), "后来改的名字");
        PetVO afterRename = petService.getById(userId, result.getPet().getId());
        assertThat(afterRename.getNickname()).isEqualTo("后来改的名字");
        assertThat(afterRename.getEncounter().getNickname()).isEmpty();
        assertThat(afterRename.getEncounter().getCardNo()).isEqualTo(result.getCardNo());
        assertThat(reunionService.getReunion(userId).getCardNo()).isEqualTo(result.getCardNo());

        petService.deleteByUserId(userId, result.getPet().getId());
        properties.setEnabled(false);
        PetReunionVO afterDelete = reunionService.getReunion(userId);
        assertThat(afterDelete.getOffer()).isNull();
        assertThat(afterDelete.getCardNo()).isEqualTo(result.getCardNo());
        assertThat(afterDelete.getNewPetId()).isNull();
        assertThat(petService.listByUserId(userId)).isEmpty();
        assertCode(() -> petService.getById(userId, result.getPet().getId()), ErrorCode.PET_NOT_FOUND);

        // 重新打开开关也不再发第二次资格
        properties.setEnabled(true);
        PetReunionVO reopened = reunionService.getReunion(userId);
        assertThat(reopened.getOffer()).isNull();
        assertThat(reopened.getCardNo()).isEqualTo(result.getCardNo());
    }

    @Test
    @DisplayName("同原型与不同原型替换均建新蛋且不撞唯一键")
    void replaceWorksForSameAndDifferentPrototype() {
        long userId = 1017L;
        PetEntity originalKoi = new PetEntity();
        originalKoi.setId("pet-koi");
        originalKoi.setUserId(userId);
        originalKoi.setPrototype("锦鲤");
        insertEligiblePet("pet-koi", userId, "锦鲤");
        PetEntity loadedKoi = petDao.selectById("pet-koi");
        PetEntity sameProto = adoptionModule.replaceForFreeReunion(userId, loadedKoi, "锦鲤");
        assertThat(sameProto.getId()).isNotEqualTo("pet-koi");
        assertThat(sameProto.getPrototype()).isEqualTo("锦鲤");
        assertThat(petDao.selectById("pet-koi").getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId)).isEqualTo(1);

        long userId2 = 1018L;
        insertEligiblePet("pet-koi-2", userId2, "锦鲤");
        PetEntity loadedKoi2 = petDao.selectById("pet-koi-2");
        PetEntity diffProto = adoptionModule.replaceForFreeReunion(userId2, loadedKoi2, "玉兔");
        assertThat(diffProto.getId()).isNotEqualTo("pet-koi-2");
        assertThat(diffProto.getPrototype()).isEqualTo("玉兔");
        assertThat(petDao.selectById("pet-koi-2").getDeletedAt()).isGreaterThan(0L);
        assertThat(activePetCount(userId2)).isEqualTo(1);
    }

    private xiaozhi.modules.pet.dto.HatchActionDTO hatchActionDto(String type, String nickname) {
        xiaozhi.modules.pet.dto.HatchActionDTO dto = new xiaozhi.modules.pet.dto.HatchActionDTO();
        dto.setType(type);
        dto.setPayload(Map.of("nickname", nickname));
        return dto;
    }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, int code) {
        assertThatThrownBy(callable).isInstanceOfSatisfying(RenException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private <T> List<T> runConcurrently(int threads, Callable<T> task) throws Exception {
        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(task);
        }
        List<Object> outcomes = runConcurrentlyCollecting(threads, tasks);
        List<T> results = new ArrayList<>();
        for (Object outcome : outcomes) {
            if (outcome instanceof Throwable t) {
                throw new AssertionError("并发任务抛出异常", t);
            }
            @SuppressWarnings("unchecked")
            T cast = (T) outcome;
            results.add(cast);
        }
        return results;
    }

    /** 所有任务同一起跑线并发执行；返回每个任务的返回值或异常对象。 */
    private List<Object> runConcurrentlyCollecting(int threads, List<Callable<?>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        return task.call();
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @MapperScan({"xiaozhi.modules.pet.dao", "xiaozhi.modules.pdc.nfc.dao", "xiaozhi.modules.device.dao"})
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class
    })
    @Import({PetAdoptionModule.class, PetReunionServiceImpl.class, PetEncounterServiceImpl.class,
            HatchActionServiceImpl.class, PdcNfcClaimServiceImpl.class})
    static class TestConfig {

        @Bean
        MybatisPlusInterceptor mybatisPlusInterceptor() {
            MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
            return interceptor;
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        PetReunionProperties petReunionProperties() {
            PetReunionProperties properties = new PetReunionProperties();
            properties.setEnabled(true);
            properties.setCutoffTime("2026-12-01T00:00:00+08:00");
            return properties;
        }

        @Bean
        PetEggAssetsProperties petEggAssetsProperties() {
            PetEggAssetsProperties properties = new PetEggAssetsProperties();
            properties.setEggAssets(Map.of(
                    "egg-0", "https://oss.eggbabe.com/egg-assets/v1/egg-0.png",
                    "egg-1", "https://oss.eggbabe.com/egg-assets/v1/egg-1.png",
                    "egg-2", "https://oss.eggbabe.com/egg-assets/v1/egg-2.png",
                    "egg-3", "https://oss.eggbabe.com/egg-assets/v1/egg-3.png",
                    "egg-4", "https://oss.eggbabe.com/egg-assets/v1/egg-4.png",
                    "egg-5", "https://oss.eggbabe.com/egg-assets/v1/egg-5.png",
                    "egg-6", "https://oss.eggbabe.com/egg-assets/v1/egg-6.png"));
            return properties;
        }

        @Bean
        NaturalLessonPolicy naturalLessonPolicy() {
            return new NaturalLessonPolicy(false);
        }

        @Bean
        PetEggAssetResolver petEggAssetResolver(PetEggAssetsProperties properties) {
            return new PetEggAssetResolver(properties);
        }

        @Bean
        PetCollectionCardService petCollectionCardService() {
            PetCollectionCardService service = mock(PetCollectionCardService.class);
            lenient().when(service.listByPetId(anyString())).thenReturn(List.of());
            return service;
        }

        @Bean
        CompanionDaysService companionDaysService() {
            CompanionDaysService service = mock(CompanionDaysService.class);
            lenient().when(service.companionDays(org.mockito.ArgumentMatchers.anyLong())).thenReturn(0);
            return service;
        }

        @Bean
        WechatPhoneGate wechatPhoneGate() {
            return mock(WechatPhoneGate.class);
        }

        @Bean
        LLMService llmService() {
            LLMService llm = mock(LLMService.class);
            lenient().when(llm.isAvailable()).thenReturn(false);
            return llm;
        }

        @Bean
        AiAgentChatHistoryDao aiAgentChatHistoryDao() {
            return mock(AiAgentChatHistoryDao.class);
        }

        @Bean
        MemoryDao memoryDao() {
            return mock(MemoryDao.class);
        }

        @Bean
        UserProfileDao userProfileDao() {
            return mock(UserProfileDao.class);
        }

        @Bean
        AgentService agentService() {
            return mock(AgentService.class);
        }

        @Bean
        PdcNfcProperties pdcNfcProperties() {
            PdcNfcProperties properties = mock(PdcNfcProperties.class);
            lenient().when(properties.isEnabled()).thenReturn(true);
            lenient().when(properties.isClaimEnabled()).thenReturn(true);
            lenient().when(properties.isReleaseReady()).thenReturn(true);
            return properties;
        }

        @Bean
        ClaimRefProtection claimRefProtection() {
            ClaimRefProtection protection = mock(ClaimRefProtection.class);
            lenient().when(protection.lookupHashes(anyString())).thenReturn(List.of(CLAIM_HASH));
            return protection;
        }

        @Bean
        PdcNfcClaimRateLimiter pdcNfcClaimRateLimiter() {
            return mock(PdcNfcClaimRateLimiter.class);
        }

        @Bean
        PdcNfcManualWriteService pdcNfcManualWriteService() {
            return mock(PdcNfcManualWriteService.class);
        }

        @Bean
        @Primary
        PetService petService(PetDao petDao, DeviceDao deviceDao, LLMService llmService,
                              AiAgentChatHistoryDao chatHistoryDao, MemoryDao memoryDao,
                              UserProfileDao userProfileDao, AgentService agentService,
                              PetCollectionCardService petCollectionCardService,
                              CompanionDaysService companionDaysService, PetEncounterService encounterService,
                              PetAdoptionModule adoptionModule) {
            return new PetServiceImpl(petDao, deviceDao, llmService,
                    chatHistoryDao, memoryDao, userProfileDao,
                    agentService, null, null,
                    new PetAvatarProperties(), new PetCollectionCardProperties(), petCollectionCardService,
                    new PetSceneProperties(), null, null, companionDaysService, adoptionModule, encounterService);
        }
    }
}
