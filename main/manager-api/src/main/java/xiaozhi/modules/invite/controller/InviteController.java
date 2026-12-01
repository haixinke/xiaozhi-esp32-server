package xiaozhi.modules.invite.controller;

import java.util.Map;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import xiaozhi.common.page.PageData;
import xiaozhi.common.utils.Result;
import xiaozhi.modules.invite.service.InviteService;
import xiaozhi.modules.invite.vo.InviteCodeVO;
import xiaozhi.modules.invite.vo.InviteStatsVO;
import xiaozhi.modules.invite.vo.InviteUsageVO;

/**
 * 邀请码管理入口：ticket 03 下线签发与核销，仅保留只读的历史查询（超管）。
 * 历史 ai_invite_code / ai_invite_usage 数据通过本控制器供运营追溯。
 */
@Tag(name = "邀请码")
@RestController
@RequestMapping("/invite")
@AllArgsConstructor
public class InviteController {

    private final InviteService inviteService;

    @GetMapping("/page")
    @Operation(summary = "分页查询邀请码（历史记录，只读）")
    @RequiresPermissions("sys:role:superAdmin")
    public Result<PageData<InviteCodeVO>> page(@RequestParam Map<String, Object> params) {
        return new Result<PageData<InviteCodeVO>>().ok(inviteService.page(params));
    }

    @GetMapping("/{id}/usage")
    @Operation(summary = "查询某邀请码使用记录（历史记录，只读）")
    @RequiresPermissions("sys:role:superAdmin")
    public Result<PageData<InviteUsageVO>> usage(@PathVariable Long id,
            @RequestParam Map<String, Object> params) {
        return new Result<PageData<InviteUsageVO>>().ok(inviteService.usageList(id, params));
    }

    @GetMapping("/stats")
    @Operation(summary = "邀请码概览统计（历史记录，只读）")
    @RequiresPermissions("sys:role:superAdmin")
    public Result<InviteStatsVO> stats() {
        return new Result<InviteStatsVO>().ok(inviteService.stats());
    }
}
