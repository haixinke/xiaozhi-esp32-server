package xiaozhi.modules.pet.constant;

/** 生图任务终态原因，区分安全处置和不可判定的技术异常。 */
public enum ImageGenFailure {
    INPUT_REJECTED, OUTPUT_REJECTED, INPUT_REVIEW, OUTPUT_REVIEW,
    CHECK_ERROR, CHECK_USER_EXPIRED, CHECK_RATE_LIMITED,
    MODEL_REJECTED, MODEL_ERROR, TIMEOUT
}
