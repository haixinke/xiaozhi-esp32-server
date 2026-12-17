package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.modules.pet.config.PetReunionProperties;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.PetReunionDao;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.vo.PetReunionOfferVO;
import xiaozhi.modules.pet.vo.PetReunionVO;

/**
 * 免费宠物重逢资格判定、offerId 签发/复验与证号读取。
 *
 * <p>资格规则：当前恰有一只未删除、来源 FREE、已破壳的宠物，且原宠物创建时间严格早于
 * 配置的活动截止时间（按上海时区解释）；账号从未核销。查询均为只读存储快照。
 */
@Slf4j
@Service
public class PetReunionServiceImpl implements PetReunionService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String OFFER_VERSION = "r1";
    private static final String DEFAULT_SIGN_SECRET = "eggbaby-reunion-offer-v1";
    private static final int SIGNATURE_BYTES = 16;
    private static final String SOURCE_FREE = "FREE";
    private static final String HATCH_STATUS_HATCHED = "HATCHED";
    private static final String KIND_VIRTUAL = "virtual";

    private final PetDao petDao;
    private final PetReunionDao petReunionDao;
    private final PetReunionProperties properties;
    /** 可替换时钟：生产按 Asia/Shanghai 解释时间基准，测试可注入固定时刻。 */
    private Clock clock = Clock.system(SHANGHAI);

    public PetReunionServiceImpl(PetDao petDao, PetReunionDao petReunionDao, PetReunionProperties properties) {
        this.petDao = petDao;
        this.petReunionDao = petReunionDao;
        this.properties = properties;
    }

    /** 测试可替换时钟；比较基准时区固定为上海，与生产时钟一致。 */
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
        if (active == null || active.size() != 1) {
            return null;
        }
        PetEntity pet = active.get(0);
        if (!SOURCE_FREE.equals(pet.getSource())
                || !HATCH_STATUS_HATCHED.equals(pet.getHatchStatus())
                || pet.getCreateDate() == null) {
            return null;
        }
        // 按同一时间点比较（上海时区内比较等价），必须严格早于截止时间（等于不符合）。
        Instant petCreatedAt = pet.getCreateDate().toInstant();
        boolean strictlyBefore = petCreatedAt.atZone(clock.getZone()).toLocalDateTime()
                .isBefore(cutoff.atZone(SHANGHAI).toLocalDateTime());
        return strictlyBefore ? pet : null;
    }

    @Override
    public ReunionOffer verifyOfferId(Long userId, String offerId) {
        requireUser(userId);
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
        Instant configuredCutoff = resolveCutoffOrWarn();
        if (configuredCutoff == null || configuredCutoff.toEpochMilli() != cutoffMillis) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID);
        }
        return new ReunionOffer(userId, petId, configuredCutoff, offerId);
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
            String secret = properties.getSignSecret();
            if (secret == null || secret.isBlank()) {
                secret = DEFAULT_SIGN_SECRET;
            }
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] full = mac.doFinal(encodedPayload.getBytes(StandardCharsets.UTF_8));
            byte[] truncated = new byte[SIGNATURE_BYTES];
            System.arraycopy(full, 0, truncated, 0, SIGNATURE_BYTES);
            return truncated;
        } catch (Exception e) {
            throw new RenException(ErrorCode.REUNION_OFFER_INVALID, e);
        }
    }

    private void requireUser(Long userId) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
    }
}
