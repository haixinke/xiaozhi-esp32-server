package xiaozhi.modules.pet.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import xiaozhi.modules.pet.entity.PetReunionEntity;

/** 重逢核销记录访问；按账号永久唯一。 */
@Mapper
public interface PetReunionDao extends BaseMapper<PetReunionEntity> {

    /** 核销事务在用户行锁之后以当前读查询已核销记录，避免快照读漏掉并发提交。 */
    @Select("SELECT * FROM ai_pet_reunion WHERE user_id = #{userId} FOR UPDATE")
    PetReunionEntity selectByUserIdForUpdate(@Param("userId") Long userId);
}
