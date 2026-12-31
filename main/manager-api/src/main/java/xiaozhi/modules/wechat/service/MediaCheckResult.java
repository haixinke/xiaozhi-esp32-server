package xiaozhi.modules.wechat.service;

import java.util.Locale;

/** 微信异步审核结论。仅请求成功且结论明确时可按内容判定。 */
public enum MediaCheckResult {
    PASS, REVIEW, RISKY, ERROR;

    /** 解析已验签回调的 errcode 和 result.suggest。缺失字段和未知值按技术异常处理。 */
    public static MediaCheckResult fromCallback(String errcode, String suggest) {
        if (!"0".equals(errcode) || suggest == null) {
            return ERROR;
        }
        return switch (suggest.toLowerCase(Locale.ROOT)) {
            case "pass" -> PASS;
            case "review" -> REVIEW;
            case "risky" -> RISKY;
            default -> ERROR;
        };
    }
}
