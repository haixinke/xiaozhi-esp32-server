package xiaozhi.modules.pet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "领养蛋请求")
public class PetAdoptDTO {

    // 邀请码入口已下线：字段保留仅为兼容老客户端反序列化，服务端不读取、不核销
    @Schema(description = "邀请码(已下线,服务端忽略此字段)", requiredMode = Schema.RequiredMode.NOT_REQUIRED,
            deprecated = true)
    private String inviteCode;
}
