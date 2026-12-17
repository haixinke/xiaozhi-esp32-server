package xiaozhi.modules.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 免费宠物重逢核销记录，按账号永久唯一。
 *
 * <p>证号由自增主键派生，插入取号与回填在同一事务内完成；{@code keeperNo} 可为空
 * （插入后待回填），唯一索引允许多条 NULL。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("ai_pet_reunion")
@Schema(description = "免费宠物重逢核销记录")
public class PetReunionEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "自增主键，证号由它派生")
    private Long id;

    @Schema(description = "账号ID，按账号永久唯一")
    private Long userId;

    @Schema(description = "服务端可验证的资格标识")
    private String offerId;

    @Schema(description = "被替换的原免费宠物ID")
    private String originalPetId;

    @Schema(description = "重逢创建的新宠物ID")
    private String newPetId;

    @Schema(description = "天使饲养员证号")
    private String keeperNo;

    @Schema(description = "规范化请求内容摘要")
    private String requestFingerprint;

    @Schema(description = "核销创建时间")
    private Date createDate;
}
