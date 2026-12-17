package xiaozhi.modules.pet.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "领养蛋请求")
public class PetAdoptDTO {

    // 邀请码入口已下线：字段保留仅为兼容老客户端反序列化，服务端不读取、不核销
    @Schema(description = "邀请码(已下线,服务端忽略此字段)", requiredMode = Schema.RequiredMode.NOT_REQUIRED,
            deprecated = true)
    private String inviteCode;

    @Schema(description = "选蛋编号 0-6(地图版免费领取可选字段，须与 encounter 同时提供)")
    private Integer eggIndex;

    @Schema(description = "相遇信息(地图版免费领取可选字段，须与 eggIndex 同时提供)")
    private PetEncounterDTO encounter;
}
