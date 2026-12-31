package xiaozhi.modules.pet.config;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xiaozhi.modules.pet.constant.ImageGenScene;

/** 仅在有效期内为指定账号的普通写真提供临时额度，缺配置时沿用正常额度。 */
@Component
public final class ImageGenEvalPolicy {
    private final Set<String> users;
    private final Instant expiresAt;
    private final int limit;

    public ImageGenEvalPolicy(@Value("${pet.image-gen.eval-enabled:false}") boolean enabled,
            @Value("${pet.image-gen.eval-user-ids:}") String ids,
            @Value("${pet.image-gen.eval-daily-limit:6000}") int limit,
            @Value("${pet.image-gen.eval-expires-at:}") String expiry) {
        this.users = enabled ? Arrays.stream(ids.split(",")).map(String::trim)
                .filter(id -> !id.isEmpty()).collect(Collectors.toUnmodifiableSet()) : Set.of();
        this.limit = limit;
        this.expiresAt = parseExpiry(expiry);
    }

    private static Instant parseExpiry(String expiry) {
        try {
            return Instant.parse(expiry.trim());
        } catch (DateTimeParseException invalid) {
            return Instant.EPOCH;
        }
    }

    /** 到期即停止接收新评测任务。 */
    public boolean active(Long userId, Instant now, boolean skipMediaCheck) {
        return !skipMediaCheck && limit > 0 && users.contains(String.valueOf(userId)) && now.isBefore(expiresAt);
    }

    /** 自然课仍使用原来的账号共享日限额。 */
    public int limit(Long userId, ImageGenScene scene, Instant now, boolean skipMediaCheck, int normal) {
        return scene == ImageGenScene.PORTRAIT && active(userId, now, skipMediaCheck) ? limit : normal;
    }
}
