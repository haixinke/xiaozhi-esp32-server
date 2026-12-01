package xiaozhi.modules.invite.service;

import java.util.Map;

import xiaozhi.common.page.PageData;
import xiaozhi.common.service.BaseService;
import xiaozhi.modules.invite.entity.InviteCodeEntity;
import xiaozhi.modules.invite.vo.InviteCodeVO;
import xiaozhi.modules.invite.vo.InviteStatsVO;
import xiaozhi.modules.invite.vo.InviteUsageVO;

/**
 * 邀请码服务：ticket 03 下线签发与核销入口，仅保留历史记录的只读查询。
 * 历史 ai_invite_code / ai_invite_usage 数据保留供追溯，不再创建/更新/删除。
 */
public interface InviteService extends BaseService<InviteCodeEntity> {

    /**
     * 分页查询邀请码（超管只读，供历史记录追溯）
     */
    PageData<InviteCodeVO> page(Map<String, Object> params);

    /**
     * 分页查询某邀请码的使用记录（超管只读）
     */
    PageData<InviteUsageVO> usageList(Long codeId, Map<String, Object> params);

    /**
     * 邀请码概览统计（超管只读）
     */
    InviteStatsVO stats();
}
