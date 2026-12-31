package xiaozhi.modules.pet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * AI生图任务创建请求
 */
@Data
@Schema(description = "AI生图任务创建请求")
public class ImageGenTaskCreateDTO {

    @NotBlank(message = "照片地址不能为空")
    @Schema(description = "用户照片 OSS URL（经 /upload/image scene=ai-gen 上传获得）")
    private String photoUrl;

    @NotBlank(message = "宠物ID不能为空")
    @Schema(description = "目标宠物ID（写真正主，必须属于当前用户且未删除）")
    private String petId;

    @Schema(description = "场景：缺省 portrait 普通写真；支持 portrait 与 natural_lesson，其他场景返回 10234")
    private String scene;

    @Schema(description = "幂等请求标识（UUID，可选；同次生成的超时/重试复用同一值）")
    private String requestId;

    @Schema(description = "批测客户端要求评测资格有效，普通小程序请求省略")
    private boolean evaluation;
}
