package xiaozhi.modules.pet.config;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 免费宠物重逢配置。
 *
 * <p>默认关闭。{@code cutoffTime} 使用字符串接入，避免 Spring 绑定把未携带时区的
 * 时间按 JVM 默认时区解释；由服务显式使用 {@link OffsetDateTime#parse(CharSequence)}
 * 解析并要求携带明确偏移。
 */
@Data
@Component
@ConfigurationProperties(prefix = "pet.reunion")
public class PetReunionProperties {

    /** 重逢开关，默认关闭；关闭时不发新资格和新核销。 */
    private boolean enabled = false;

    /** 活动截止时间（带时区的 ISO-8601 时间点），原宠物创建时间须严格早于该时间。 */
    private String cutoffTime = "";

    /** offerId 签名密钥；未配置时使用进程启动时随机生成的密钥，重启后旧 offerId 失效。 */
    private String signSecret = "";

    /**
     * 解析截止时间为绝对时间点。缺失、为空、未携带时区或格式非法时返回 null。
     *
     * @return 截止时间点；不可用时返回 null
     */
    public Instant parseCutoffTime() {
        String value = cutoffTime == null ? "" : cutoffTime.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 截止时间配置是否缺失或非法，用于触发脱敏告警。 */
    public boolean hasInvalidCutoffTime() {
        return parseCutoffTime() == null;
    }
}
