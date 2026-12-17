package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.modules.pet.config.PetReunionProperties;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.PetReunionDao;
import xiaozhi.modules.pet.dto.PetReunionRedeemDTO;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.service.PetEncounterRequest;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.vo.PetReunionOfferVO;
import xiaozhi.modules.pet.vo.PetReunionRedeemVO;
import xiaozhi.modules.pet.vo.PetReunionVO;
import xiaozhi.modules.pet.vo.PetVO;

/**
 * 免费宠物重逢资格判定、offerId 签发/复验、核销与证号读取。
 *
 * <p>资格规则：当前恰有一只未删除、来源 FREE、已破壳的宠物，且原宠物创建时间严格早于
 * 配置的活动截止时间（按解析后的绝对时间点比较）；账号从未核销。查询均为只读存储快照。
 * 核销事务由本服务编排：沿用领养用户行锁，锁后当前读核销记录与活跃宠物，
 * 复验资格后只逻辑删除资格绑定的原免费宠物并复用免费建蛋逻辑。
 */
@Slf4j
@Service
public class PetReunionServiceImpl implements PetReunionService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String OFFER_VERSION = "r1";
    private static final int SIGN_SECRET_BYTES = 32;
    private static final int SIGNATURE_BYTES = 16;
    private static final String SOURCE_FREE = "FREE";
    private static final String HATCH_STATUS_HATCHED = "HATCHED";
    private static final String KIND_VIRTUAL = "virtual";
    private static final List<String> PROTOTYPES = List.of("锦鲤", "玉兔");

    private final PetDao petDao;
    private final PetReunionDao petReunionDao;
    private final PetReunionProperties properties;
    private final PetAdoptionModule adoptionModule;
    private final PetEncounterService petEncounterService;
    private final PetService petService;
    /** 可替换时钟（测试注入）；时间点比较统一基于绝对 Instant，不依赖时钟时区。 */
    private Clock clock = Clock.system(SHANGHAI);

    /** 未配置签名密钥时的进程内随机密钥：同一进程 offerId 稳定，重启后旧 offerId 自动失效。 */
    private final byte[] fallbackSignSecret = generateFallbackSignSecret();

    /** 仅只读资格查询/复验使用的轻量构造（测试与查询集成复用）。 */
    public PetReunionServiceImpl(PetDao petDao, PetReunionDao petReunionDao, PetReunionProperties properties) {
        this(petDao, petReunionDao, properties, null, null, null);
    }

    @Autowired
    public PetReunionServiceImpl(PetDao petDao, PetReunionDao petReunionDao, PetReunionProperties properties,
                                 PetAdoptionModule adoptionModule, PetEncounterService petEncounterService,
                                 PetService petService) {
        this.petDao = petDao;
        this.petReunionDao = petReunionDao;
        this.properties = properties;
        this.adoptionModule = adoptionModule;
        this.petEncounterService = petEncounterService;
        this.petService = petService;
        warnIfSignSecretMissing();
    }

    /** 测试可替换时钟；资格时间比较统一按绝对时间点，不受时钟时区影响。 */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    @Override
    public PetReunionVO getReunion(Long userId) {
        requireUser(userId);
        PetReunionVO result = new PetReunionVO();
        PetReunionEntity redeemed = findRedeemed(userId);
        if (redeemed != null) {
            result.setCardNo(redeemed.getKeeperNo());
            result.setNewPetId(visibleNewPetId(userId, redeemed.getNewPetId()));
            return result;
        }
        if (!properties.isEnabled()) {
            return result;
        }
        PetEntity eligiblePet = findEligibleOriginalPet(userId);
        if (eligiblePet == null) {
            return result;
        }
        Instant cutoff = properties.parseCutoffTime();
        PetReunionOfferVO offer = new PetReunionOfferVO();
        offer.setOfferId(buildOfferId(userId, eligiblePet.getId(), cutoff));
        offer.setKind(KIND_VIRTUAL);
        offer.setPetId(eligiblePet.getId());
        offer.setCardNo(null);
        result.setOffer(offer);
        return result;
    }

    @Override
    public PetEntity findEligibleOriginalPet(Long userId) {
        requireUser(userId);
        if (!properties.isEnabled()) {
            return null;
        }
        Instant cutoff = resolveCutoffOrWarn();
        if (cutoff == null) {
            return null;
        }
        List<PetEntity> active = petDao.selectList(
                new QueryWrapper<PetEntity>().eq("user_id", userId).eq("deleted_at", 0));
        return eligibleFrom(active, cutoff);
    }

    /** 在给定活跃宠物集合中判定唯一可重逢的 FREE 已破壳宠物，截止时间严格早于才符合。 */
    private PetEntity eligibleFrom(List<PetEntity> active, Instant cutoff) {
        if (active == null || active.size() != 1) {
            return null;
        }
        PetEntity pet = active.get(0);
        if (pet == null || !SOURCE_FREE.equals(pet.getSource())
                || !HATCH_STATUS_HATCHED.equals(pet.getHatchStatus())
                || pet.getCreateDate() == null) {
            return null;
        }
        // 统一按绝对时间点比较，不依赖 JVM 或时钟时区；必须严格早于截止时间（等于不符合）。
        return pet.getCreateDate().toInstant().isBefore(cutoff) ? pet : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PetReunionRedeemVO redeem(Long userId, PetReunionRedeemDTO dto) {
        requireUser(userId);
        requireRedeemCollaborators();
        if (dto == null) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        // 先校验选蛋与相遇白名单参数（10233），再复验 offerId 绑定（10230），不触碰数据库写入。
        PetEncounterRequest encounterRequest = petEncounterService.validate(dto.getIndex(), dto.getEncounter());
        if (encounterRequest == null) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        // 只做签名与账号/原宠物绑定的解析；截止时间与开关留到首次核销时复验，已核销重放始终可用。
        ParsedOffer offer = parseOfferId(userId, dto.getOfferId());
        String fingerprint = fingerprint(offer.offerId(), encounterRequest);

        // 沿用领养用户行锁串行化同账号的领取/删除/重逢；锁后以当前读检查核销记录与活跃宠物。
        adoptionModule.lockUser(userId);
        PetReunionEntity redeemed = petReunionDao.selectByUserIdForUpdate(userId);
        if (redeemed != null) {
            return replay(userId, redeemed, offer, fingerprint);
        }
        // 首次核销才检查开关、截止时间与资格绑定（已核销重放始终可用）。
        if (!properties.isEnabled()) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        Instant cutoff = resolveCutoffOrWarn();
        if (cutoff == null || cutoff.toEpochMilli() != offer.cutoffMillis()) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        List<PetEntity> active = adoptionModule.activeForUpdate(userId);
        PetEntity original = eligibleFrom(active, cutoff);
        if (original == null || !Objects.equals(offer.petId(), original.getId())) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        // 仅替换本次资格绑定的原 FREE 宠物：先逻辑删除释放名额，再随机原型创建新免费蛋。
        String prototype = PROTOTYPES.get(ThreadLocalRandom.current().nextInt(PROTOTYPES.size()));
        PetEntity newPet = adoptionModule.replaceForFreeReunion(userId, original, prototype);
        if (newPet == null || newPet.getId() == null || newPet.getId().equals(original.getId())) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        petEncounterService.save(userId, newPet.getId(), encounterRequest);

        PetReunionEntity record = new PetReunionEntity();
        record.setUserId(userId);
        record.setOfferId(offer.offerId());
        record.setOriginalPetId(original.getId());
        record.setNewPetId(newPet.getId());
        record.setRequestFingerprint(fingerprint);
        record.setCreateDate(new Date());
        petReunionDao.insert(record);
        if (record.getId() == null || record.getId() <= 0) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        String keeperNo = keeperNoFor(record.getId());
        record.setKeeperNo(keeperNo);
        petReunionDao.updateById(record);

        PetVO petVO = petService.toVO(newPet);
        PetReunionRedeemVO result = new PetReunionRedeemVO();
        result.setCardNo(keeperNo);
        result.setPet(petVO);
        log.info("重逢核销成功 userId={}, newPetId={}", userId, newPet.getId());
        return result;
    }

    /** 命中已核销记录：同账号同资格同指纹返回同一证号与当前快照；其余冲突或宠物不可用。 */
    private PetReunionRedeemVO replay(Long userId, PetReunionEntity redeemed, ParsedOffer offer,
                                     String fingerprint) {
        if (!Objects.equals(redeemed.getOriginalPetId(), offer.petId())) {
            // 资格与原宠物不符：失效资格不得改走普通领养或覆盖已有核销事实。
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        if (!Objects.equals(redeemed.getOfferId(), offer.offerId())
                || !Objects.equals(redeemed.getRequestFingerprint(), fingerprint)) {
            throw new RenException(ErrorCode.REUNION_CONFLICT);
        }
        PetEntity newPet = redeemed.getNewPetId() == null ? null : petDao.selectById(redeemed.getNewPetId());
        if (newPet == null || newPet.isDeleted() || !Objects.equals(userId, newPet.getUserId())) {
            // 不泄露旧宠物数据：已核销但新宠物不可见时提示恢复证号与列表。
            throw new RenException(ErrorCode.REUNION_PET_UNAVAILABLE);
        }
        PetReunionRedeemVO result = new PetReunionRedeemVO();
        result.setCardNo(redeemed.getKeeperNo());
        result.setPet(petService.toVO(newPet));
        return result;
    }

    /** 规范化指纹：offerId、选蛋编号与白名单 encounter 字段（beats 顺序有意义），稳定 SHA-256 摘要。 */
    private String fingerprint(String offerId, PetEncounterRequest request) {
        StringBuilder canonical = new StringBuilder();
        canonical.append(offerId == null ? "" : offerId).append('\n')
                .append(request.eggIndex()).append('\n')
                .append(request.gift()).append('\n')
                .append(request.trait()).append('\n');
        List<Integer> beats = request.beats() == null ? List.of() : request.beats();
        for (int i = 0; i < beats.size(); i++) {
            if (i > 0) {
                canonical.append(',');
            }
            canonical.append(beats.get(i));
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID, e);
        }
    }

    @Override
    public ReunionOffer verifyOfferId(Long userId, String offerId) {
        requireUser(userId);
        ParsedOffer parsed = parseOfferId(userId, offerId);
        Instant configuredCutoff = resolveCutoffOrWarn();
        if (configuredCutoff == null || configuredCutoff.toEpochMilli() != parsed.cutoffMillis()) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        return new ReunionOffer(userId, parsed.petId(), configuredCutoff, parsed.offerId());
    }

    /** 解析并校验 offerId 的签名、账号与原宠物绑定；不比较当前配置的截止时间。 */
    private ParsedOffer parseOfferId(Long userId, String offerId) {
        if (offerId == null || offerId.isBlank()) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        String[] parts = offerId.split("\\.", -1);
        if (parts.length != 3 || !OFFER_VERSION.equals(parts[0])) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        byte[] expectedSignature = sign(parts[1]);
        byte[] actualSignature;
        try {
            actualSignature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        if (!MessageDigest.isEqual(expectedSignature, actualSignature)) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        String[] fields = payload.split("\\|", -1);
        if (fields.length != 3) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        Long payloadUserId;
        Long cutoffMillis;
        try {
            payloadUserId = Long.parseLong(fields[0]);
            cutoffMillis = Long.parseLong(fields[2]);
        } catch (NumberFormatException e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        String petId = fields[1];
        if (petId.isEmpty() || !userId.equals(payloadUserId)) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        return new ParsedOffer(offerId, petId, cutoffMillis);
    }

    /** 签名与账号绑定已复验的资格内容（尚未比对当前配置截止时间）。 */
    private record ParsedOffer(String offerId, String petId, long cutoffMillis) {
    }

    @Override
    public PetReunionEntity findRedeemed(Long userId) {
        if (userId == null) {
            return null;
        }
        return petReunionDao.selectOne(
                new QueryWrapper<PetReunionEntity>().eq("user_id", userId));
    }

    @Override
    public String keeperNoFor(Long reunionId) {
        if (reunionId == null || reunionId <= 0) {
            throw new IllegalArgumentException("核销记录主键无效");
        }
        return String.format("%06d", reunionId);
    }

    private void requireRedeemCollaborators() {
        if (adoptionModule == null || petEncounterService == null || petService == null) {
            throw new IllegalStateException("重逢核销依赖未完整装配");
        }
    }

    private String visibleNewPetId(Long userId, String newPetId) {
        if (newPetId == null || newPetId.isBlank()) {
            return null;
        }
        PetEntity pet = petDao.selectById(newPetId);
        if (pet == null || pet.isDeleted() || !Objects.equals(userId, pet.getUserId())) {
            return null;
        }
        return pet.getId();
    }

    private Instant resolveCutoffOrWarn() {
        Instant cutoff = properties.parseCutoffTime();
        if (cutoff == null) {
            // 脱敏告警：不输出配置原文，避免把可能的内网信息写入日志。
            log.warn("pet.reunion.cutoff-time 未配置或不是带时区的合法时间点，拒绝签发/核销重逢资格");
        }
        return cutoff;
    }

    private String buildOfferId(Long userId, String petId, Instant cutoff) {
        String payload = userId + "|" + petId + "|" + cutoff.toEpochMilli();
        String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String encodedSignature = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(encodedPayload));
        return OFFER_VERSION + "." + encodedPayload + "." + encodedSignature;
    }

    private byte[] sign(String encodedPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(resolveSignSecretBytes(), "HmacSHA256"));
            byte[] full = mac.doFinal(encodedPayload.getBytes(StandardCharsets.UTF_8));
            byte[] truncated = new byte[SIGNATURE_BYTES];
            System.arraycopy(full, 0, truncated, 0, SIGNATURE_BYTES);
            return truncated;
        } catch (Exception e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID, e);
        }
    }

    private byte[] resolveSignSecretBytes() {
        String configured = properties.getSignSecret();
        if (configured == null || configured.isBlank()) {
            return fallbackSignSecret;
        }
        return configured.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] generateFallbackSignSecret() {
        byte[] seed = new byte[SIGN_SECRET_BYTES];
        new SecureRandom().nextBytes(seed);
        return HexFormat.of().formatHex(seed).getBytes(StandardCharsets.UTF_8);
    }

    private void warnIfSignSecretMissing() {
        String configured = properties.getSignSecret();
        if (configured == null || configured.isBlank()) {
            // 脱敏告警：只提示配置项缺失，不输出密钥内容。
            log.warn("pet.reunion.sign-secret 未配置，使用进程内随机密钥签发 offerId；服务重启后旧 offerId 失效");
        }
    }

    private void requireUser(Long userId) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
    }
}
