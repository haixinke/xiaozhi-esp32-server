package xiaozhi.modules.pet.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import xiaozhi.modules.pet.entity.PetReunionEntity;

/** 重逢核销记录访问；按账号永久唯一。 */
@Mapper
public interface PetReunionDao extends BaseMapper<PetReunionEntity> {
}
