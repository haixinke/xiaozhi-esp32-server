package xiaozhi.modules.pet.service.impl;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import xiaozhi.modules.wechat.service.MediaCheckResult;

/**
 * 微信审核回调早到暂存缓存。
 *
 * <p>审核回调可能先于审核标识（trace_id）落库到达：提交审核返回 trace_id 后、
 * 绑定到任务记录前存在短暂窗口。已验证但暂未匹配到任务的回调按 trace_id 暂存，
 * 绑定完成后立即取回补处理；超过 TTL 未匹配则丢弃，避免无界增长。
 * 重复回调保留先到的一条，最终仍由状态机条件更新保证只生效一次。trace_id 不写入日志。
 */
@Component
public class ImageGenCallbackCache {

    /** 微信 mediaCheckAsync 标称 30 分钟内回调，缓存略宽于该窗口 */
    static final long DEFAULT_TTL_MS = 60L * 60 * 1000;

    private final long ttlMs;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public ImageGenCallbackCache() {
        this(DEFAULT_TTL_MS);
    }

    ImageGenCallbackCache(long ttlMs) {
        this.ttlMs = ttlMs;
    }

    /**
     * 暂存尚未匹配到任务的审核回调。同一 trace_id 已有未过期记录时保留先到结论。
     */
    public void remember(String traceId, MediaCheckResult result) {
        if (StringUtils.isBlank(traceId)) {
            return;
        }
        long now = System.currentTimeMillis();
        purgeExpired(now);
        entries.compute(traceId, (key, existing) -> {
            if (existing != null && existing.expireAt >= now) {
                return existing;
            }
            return new Entry(result, now + ttlMs);
        });
    }

    /**
     * 取出并移除暂存的审核回调。
     *
     * @return 未过期时返回审核结论或技术异常；没有暂存或已过期返回 null
     */
    public MediaCheckResult poll(String traceId) {
        if (StringUtils.isBlank(traceId)) {
            return null;
        }
        Entry entry = entries.remove(traceId);
        if (entry == null || entry.expireAt < System.currentTimeMillis()) {
            return null;
        }
        return entry.result;
    }

    private void purgeExpired(long now) {
        // 仅在写入时清理，回调频率低、条目少
        if (entries.size() < 64) {
            return;
        }
        Iterator<Map.Entry<String, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue().expireAt < now) {
                iterator.remove();
            }
        }
    }

    private record Entry(MediaCheckResult result, long expireAt) {
    }
}
