package xiaozhi.modules.pet.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pet.config.PetReunionProperties;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.PetReunionDao;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.vo.PetReunionVO;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("PetReunionServiceImpl 资格判定与 offerId 复验")
class PetReunionServiceImplTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Long USER_ID = 7L;
    private static final String CUTOFF = "2026-12-01T00:00:00+08:00";

    private PetDao petDao;
    private PetReunionDao reunionDao;
    private PetReunionProperties properties;
    private PetReunionServiceImpl service;

    @BeforeAll
    static void messages() {
        MessageSourceMockSupport.install();
    }

    @BeforeEach
    void setup() {
        petDao = mock(PetDao.class);
        reunionDao = mock(PetReunionDao.class);
        properties = new PetReunionProperties();
        properties.setEnabled(true);
        properties.setCutoffTime(CUTOFF);
        service = new PetReunionServiceImpl(petDao, reunionDao, properties);
        when(reunionDao.selectOne(any())).thenReturn(null);
    }

    private static PetEntity pet(String id, String source, String status, LocalDateTime createdAtShanghai) {
        PetEntity pet = new PetEntity();
        pet.setId(id);
        pet.setUserId(USER_ID);
        pet.setSource(source);
        pet.setHatchStatus(status);
        pet.setDeletedAt(0L);
        pet.setCreateDate(createdAtShanghai == null ? null
                : Date.from(createdAtShanghai.atZone(SHANGHAI).toInstant()));
        return pet;
    }

    @Test
    @DisplayName("截止前领养且已破壳的 FREE 宠物获得稳定资格，重复查询结果一致且不写库")
    void eligibleFreePetGetsStableOffer() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 30, 23, 59, 59))));

        PetReunionVO first = service.getReunion(USER_ID);
        PetReunionVO second = service.getReunion(USER_ID);

        assertThat(first.getOffer()).isNotNull();
        assertThat(first.getOffer().getOfferId()).isNotBlank();
        assertThat(first.getOffer().getKind()).isEqualTo("virtual");
        assertThat(first.getOffer().getPetId()).isEqualTo("pet-1");
        assertThat(first.getOffer().getCardNo()).isNull();
        assertThat(first.getCardNo()).isNull();
        assertThat(first.getNewPetId()).isNull();
        assertThat(second.getOffer().getOfferId()).isEqualTo(first.getOffer().getOfferId());
        verify(reunionDao, never()).insert(any(PetReunionEntity.class));
        verify(reunionDao, never()).updateById(any(PetReunionEntity.class));
    }

    @Test
    @DisplayName("恰好截止、截止后、缺失创建时间都不发资格")
    void cutoffBoundaryAndMissingTimeRejected() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-equal", "FREE", "HATCHED", LocalDateTime.of(2026, 12, 1, 0, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-late", "FREE", "HATCHED", LocalDateTime.of(2026, 12, 1, 0, 0, 1))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-missing", "FREE", "HATCHED", null)));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
    }

    @Test
    @DisplayName("截止时间按绝对时间点比较，不依赖注入时钟的时区")
    void cutoffComparedByInstantRegardlessOfClockZone() {
        // 注入非上海时区时钟：若按各自本地时间比较会把 16:30Z 误判为截止前。
        service.setClock(Clock.fixed(Instant.parse("2026-11-30T16:00:00Z"), ZoneId.of("UTC")));
        when(petDao.selectList(any())).thenReturn(List.of(petAtInstant("pet-before", Instant.parse("2026-11-30T15:59:59Z"))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNotNull();

        when(petDao.selectList(any())).thenReturn(List.of(petAtInstant("pet-equal", Instant.parse("2026-11-30T16:00:00Z"))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(petAtInstant("pet-after", Instant.parse("2026-11-30T16:30:00Z"))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        service.setClock(Clock.fixed(Instant.parse("2026-11-30T16:00:00Z"), ZoneId.of("America/Los_Angeles")));
        when(petDao.selectList(any())).thenReturn(List.of(petAtInstant("pet-after-2", Instant.parse("2026-12-01T02:00:00Z"))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
    }

    private static PetEntity petAtInstant(String id, Instant createdAt) {
        PetEntity pet = pet(id, "FREE", "HATCHED", null);
        pet.setCreateDate(Date.from(createdAt));
        return pet;
    }

    @Test
    @DisplayName("未破壳、NFC、DEVICE_BIRTH、INVITE_CODE 未迁移、无宠、多宠均不发资格")
    void ineligibleCombinations() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("egg", "FREE", "EGG", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("nfc", "NFC", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("birth", "DEVICE_BIRTH", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("invite", "INVITE_CODE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of());
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        when(petDao.selectList(any())).thenReturn(List.of(
                pet("a", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0)),
                pet("b", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
    }

    @Test
    @DisplayName("迁移后 FREE 来源按当前值放行，且仅一只活跃 FREE 时忽略已删除行")
    void migratedFreeSourceEligible() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("migrated", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer().getPetId()).isEqualTo("migrated");
    }

    @Test
    @DisplayName("开关关闭不发资格")
    void disabledSwitchYieldsNoOffer() {
        properties.setEnabled(false);
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
        verify(petDao, never()).selectList(any());
    }

    @Test
    @DisplayName("截止时间缺失或非法拒绝发资格")
    void invalidCutoffYieldsNoOffer() {
        properties.setCutoffTime("2026-12-01T00:00:00");
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();

        properties.setCutoffTime("");
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
        verify(petDao, never()).selectList(any());
    }

    @Test
    @DisplayName("已核销只读证号，newPetId 仅在新宠物仍可见且属于本人时返回，不再发资格")
    void redeemedReturnsCardNoAndVisibleNewPet() {
        PetReunionEntity redeemed = new PetReunionEntity();
        redeemed.setUserId(USER_ID);
        redeemed.setKeeperNo("000007");
        redeemed.setNewPetId("new-pet");
        when(reunionDao.selectOne(any())).thenReturn(redeemed);
        PetEntity visibleNewPet = pet("new-pet", "FREE", "HATCHED", LocalDateTime.of(2026, 12, 2, 0, 0));
        when(petDao.selectById("new-pet")).thenReturn(visibleNewPet);

        PetReunionVO vo = service.getReunion(USER_ID);
        assertThat(vo.getOffer()).isNull();
        assertThat(vo.getCardNo()).isEqualTo("000007");
        assertThat(vo.getNewPetId()).isEqualTo("new-pet");
        verify(petDao, never()).selectList(any());

        visibleNewPet.setDeletedAt(System.currentTimeMillis());
        PetReunionVO deleted = service.getReunion(USER_ID);
        assertThat(deleted.getCardNo()).isEqualTo("000007");
        assertThat(deleted.getNewPetId()).isNull();

        PetEntity othersPet = pet("new-pet", "FREE", "HATCHED", LocalDateTime.of(2026, 12, 2, 0, 0));
        othersPet.setUserId(999L);
        when(petDao.selectById("new-pet")).thenReturn(othersPet);
        assertThat(service.getReunion(USER_ID).getNewPetId()).isNull();

        when(petDao.selectById("new-pet")).thenReturn(null);
        assertThat(service.getReunion(USER_ID).getNewPetId()).isNull();
    }

    @Test
    @DisplayName("offerId 复验绑定账号、原宠物与活动截止时间，跨账号或篡改无效")
    void offerIdVerificationBindsAccountPetAndCutoff() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        String offerId = service.getReunion(USER_ID).getOffer().getOfferId();

        PetReunionService.ReunionOffer verified = service.verifyOfferId(USER_ID, offerId);
        assertThat(verified.userId()).isEqualTo(USER_ID);
        assertThat(verified.petId()).isEqualTo("pet-1");
        assertThat(verified.cutoff()).isEqualTo(Instant.parse("2026-11-30T16:00:00Z"));
        assertThat(verified.offerId()).isEqualTo(offerId);

        // 跨账号无效
        assertInvalid(() -> service.verifyOfferId(8L, offerId));
        // 改尾字符无效
        char last = offerId.charAt(offerId.length() - 1);
        String tampered = offerId.substring(0, offerId.length() - 1) + (last == 'A' ? 'B' : 'A');
        assertInvalid(() -> service.verifyOfferId(USER_ID, tampered));
        // 空值无效
        assertInvalid(() -> service.verifyOfferId(USER_ID, null));
        assertInvalid(() -> service.verifyOfferId(USER_ID, "junk"));
        // 配置截止时间变化后旧 offerId 失效
        properties.setCutoffTime("2026-12-02T00:00:00+08:00");
        assertInvalid(() -> service.verifyOfferId(USER_ID, offerId));
        // 截止时间非法时也拒绝
        properties.setCutoffTime("bad");
        assertInvalid(() -> service.verifyOfferId(USER_ID, offerId));
    }


    @Test
    @DisplayName("未配置签名密钥时输出脱敏告警；同进程 offerId 稳定，跨进程（模拟重启）旧 offerId 失效")
    void missingSignSecretWarnsAndFallbackSecretIsPerProcess(CapturedOutput output) {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        String offerId = service.getReunion(USER_ID).getOffer().getOfferId();
        assertThat(service.getReunion(USER_ID).getOffer().getOfferId()).isEqualTo(offerId);
        assertThat(service.verifyOfferId(USER_ID, offerId).petId()).isEqualTo("pet-1");

        // 新实例模拟进程重启：随机密钥不同，旧 offerId 按资格失效拒绝
        PetReunionServiceImpl restarted = new PetReunionServiceImpl(petDao, reunionDao, properties);
        assertThat(output.getOut()).contains("pet.reunion.sign-secret");
        assertThat(restarted.getReunion(USER_ID).getOffer().getOfferId()).isNotEqualTo(offerId);
        assertInvalid(() -> restarted.verifyOfferId(USER_ID, offerId));

        // 配置密钥后同一密钥跨实例稳定
        properties.setSignSecret("configured-test-secret-value");
        PetReunionServiceImpl first = new PetReunionServiceImpl(petDao, reunionDao, properties);
        PetReunionServiceImpl second = new PetReunionServiceImpl(petDao, reunionDao, properties);
        String configuredOffer = first.getReunion(USER_ID).getOffer().getOfferId();
        assertThat(second.verifyOfferId(USER_ID, configuredOffer).petId()).isEqualTo("pet-1");
    }

    @Test
    @DisplayName("截止时间缺失或非法时输出脱敏告警日志，不包含配置原文")
    void invalidCutoffLogsSanitizedWarning(CapturedOutput output) {
        properties.setCutoffTime("secret-host-internal-time");
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.getReunion(USER_ID).getOffer()).isNull();
        assertThat(output.getOut()).contains("pet.reunion.cutoff-time");
        assertThat(output.getOut()).doesNotContain("secret-host-internal-time");
    }

    @Test
    @DisplayName("findEligibleOriginalPet 复用同一资格判定并在开关关闭时拒绝")
    void findEligibleOriginalPetSharesRules() {
        when(petDao.selectList(any())).thenReturn(List.of(
                pet("pet-1", "FREE", "HATCHED", LocalDateTime.of(2026, 11, 1, 0, 0))));
        assertThat(service.findEligibleOriginalPet(USER_ID).getId()).isEqualTo("pet-1");
        properties.setEnabled(false);
        assertThat(service.findEligibleOriginalPet(USER_ID)).isNull();
    }


    @Test
    @DisplayName("证号由自增主键生成最少六位且不截断")
    void keeperNoFormat() {
        assertThat(service.keeperNoFor(1L)).isEqualTo("000001");
        assertThat(service.keeperNoFor(123456L)).isEqualTo("123456");
        assertThat(service.keeperNoFor(1234567890L)).isEqualTo("1234567890");
    }

    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable).isInstanceOfSatisfying(RenException.class,
                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.REUNION_OFFER_INVALID));
    }
}
