package xiaozhi.modules.invite.service.impl;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import xiaozhi.common.page.PageData;
import xiaozhi.common.service.impl.BaseServiceImpl;
import xiaozhi.modules.invite.constant.InviteCodeType;
import xiaozhi.modules.invite.dao.InviteCodeDao;
import xiaozhi.modules.invite.dao.InviteUsageDao;
import xiaozhi.modules.invite.entity.InviteCodeEntity;
import xiaozhi.modules.invite.entity.InviteUsageEntity;
import xiaozhi.modules.invite.service.InviteService;
import xiaozhi.modules.invite.vo.InviteCodeVO;
import xiaozhi.modules.invite.vo.InviteStatsVO;
import xiaozhi.modules.invite.vo.InviteUsageVO;

import lombok.extern.slf4j.Slf4j;

/**
 * 邀请码服务实现：ticket 03 下线签发与核销入口，仅保留只读查询供历史记录追溯。
 * 历史 ai_invite_code / ai_invite_usage 数据完整保留，不进行任何写操作。
 */
@Slf4j
@Service
public class InviteServiceImpl extends BaseServiceImpl<InviteCodeDao, InviteCodeEntity>
        implements InviteService {

    @Autowired
    private InviteUsageDao inviteUsageDao;

    private InviteCodeVO toVO(InviteCodeEntity e) {
        InviteCodeVO vo = new InviteCodeVO();
        vo.setId(e.getId());
        vo.setCode(e.getCode());
        vo.setType(e.getType());
        vo.setOwnerUserId(e.getOwnerUserId());
        vo.setQuota(e.getQuota());
        vo.setUsedCount(e.getUsedCount());
        vo.setRemaining(e.getRemaining());
        vo.setStatus(e.getStatus());
        vo.setExpireTime(e.getExpireTime());
        vo.setRemark(e.getRemark());
        vo.setCreateDate(e.getCreateDate());
        return vo;
    }

    @Override
    public PageData<InviteCodeVO> page(Map<String, Object> params) {
        IPage<InviteCodeEntity> page = getPage(params, "create_date", false);
        QueryWrapper<InviteCodeEntity> wrapper = new QueryWrapper<>();
        if (params.get("type") != null) {
            wrapper.eq("type", params.get("type"));
        }
        if (params.get("status") != null) {
            wrapper.eq("status", params.get("status"));
        }
        if (params.get("ownerUserId") != null) {
            wrapper.eq("owner_user_id", params.get("ownerUserId"));
        }
        IPage<InviteCodeEntity> result = baseDao.selectPage(page, wrapper);
        List<InviteCodeVO> list = result.getRecords().stream()
                .map(this::toVO).collect(Collectors.toList());
        return new PageData<>(list, result.getTotal());
    }

    @Override
    public PageData<InviteUsageVO> usageList(Long codeId, Map<String, Object> params) {
        long cur = params.get("page") == null ? 1 : Long.parseLong(params.get("page").toString());
        long limit = params.get("limit") == null ? 10 : Long.parseLong(params.get("limit").toString());
        Page<InviteUsageEntity> page = new Page<>(cur, limit);
        QueryWrapper<InviteUsageEntity> wrapper =
                new QueryWrapper<InviteUsageEntity>().eq("code_id", codeId);
        IPage<InviteUsageEntity> result = inviteUsageDao.selectPage(page, wrapper);
        List<InviteUsageVO> list = result.getRecords().stream()
                .map(this::toUsageVO).collect(Collectors.toList());
        return new PageData<>(list, result.getTotal());
    }

    @Override
    public InviteStatsVO stats() {
        InviteStatsVO vo = new InviteStatsVO();
        vo.setTotalCodes(toInt(baseDao.selectCount(null)));
        vo.setTotalConsumed(toInt(inviteUsageDao.selectCount(null)));
        vo.setPersonalCount(toInt(baseDao.selectCount(
                new QueryWrapper<InviteCodeEntity>().eq("type", InviteCodeType.PERSONAL))));
        vo.setEnterpriseCount(toInt(baseDao.selectCount(
                new QueryWrapper<InviteCodeEntity>().eq("type", InviteCodeType.ENTERPRISE))));
        return vo;
    }

    private static int toInt(Long v) {
        return v == null ? 0 : Math.toIntExact(v);
    }

    private InviteUsageVO toUsageVO(InviteUsageEntity e) {
        InviteUsageVO vo = new InviteUsageVO();
        vo.setId(e.getId());
        vo.setCodeId(e.getCodeId());
        vo.setInviteeUserId(e.getInviteeUserId());
        vo.setCreateDate(e.getCreateDate());
        return vo;
    }
}
