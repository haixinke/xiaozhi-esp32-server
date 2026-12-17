package xiaozhi.modules.pet.constant;

/**
 * AI生图场景。
 *
 * <p>普通写真为 {@link #PORTRAIT}，缺省与存量任务均归入该场景；
 * {@link #NATURAL_LESSON} 为自然课合影预留，场景可用性与模板选择由服务端判定，
 * 未开放时拒绝新任务（10234），已受理的旧请求仍可按 requestId 恢复。
 */
public enum ImageGenScene {

    /** 普通写真：已破壳宠物 + IP 参考图 + 写真文案 */
    PORTRAIT("portrait", null),

    /** 自然课合影：预留场景，模板版本供后续工单启用 */
    NATURAL_LESSON("natural_lesson", "natural-lesson-v1");

    /** 缺省场景编码 */
    public static final String DEFAULT_CODE = "portrait";

    private final String code;

    /** 该场景生成模板版本快照，null 表示沿用历史旧模板 */
    private final String templateVersion;

    ImageGenScene(String code, String templateVersion) {
        this.code = code;
        this.templateVersion = templateVersion;
    }

    public String getCode() {
        return code;
    }

    public String getTemplateVersion() {
        return templateVersion;
    }

    /**
     * 按客户端编码解析场景，大小写敏感地匹配正式编码。
     *
     * @param code 场景编码；null 或空白按缺省普通写真处理
     * @return 匹配的场景；未知场景返回 null，由调用方返回 10234
     */
    public static ImageGenScene fromCode(String code) {
        if (code == null || code.isBlank()) {
            return PORTRAIT;
        }
        String normalized = code.trim();
        for (ImageGenScene scene : values()) {
            if (scene.code.equals(normalized)) {
                return scene;
            }
        }
        return null;
    }
}
