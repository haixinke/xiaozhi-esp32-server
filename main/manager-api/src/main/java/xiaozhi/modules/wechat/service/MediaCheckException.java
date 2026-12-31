package xiaozhi.modules.wechat.service;

import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.modules.pet.constant.ImageGenFailure;

/** 微信图片审核提交失败。保留业务错误码，避免传递上游请求地址、凭据和原始错误描述。 */
public final class MediaCheckException extends RenException {

    private final int errcode;

    public MediaCheckException(int errcode) {
        super(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        this.errcode = errcode;
    }

    /** 仅在审核提交阶段使用。微信分别限制分钟频次、每日总量和重复请求。 */
    public static ImageGenFailure classify(Throwable cause) {
        if (!(cause instanceof MediaCheckException check)) {
            return ImageGenFailure.CHECK_ERROR;
        }
        return switch (check.errcode) {
            case 61010 -> ImageGenFailure.CHECK_USER_EXPIRED;
            case 44991, 45009, 87020 -> ImageGenFailure.CHECK_RATE_LIMITED;
            default -> ImageGenFailure.CHECK_ERROR;
        };
    }
}
