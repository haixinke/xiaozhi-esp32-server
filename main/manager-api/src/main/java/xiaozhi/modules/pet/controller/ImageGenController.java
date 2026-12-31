package xiaozhi.modules.pet.controller;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.utils.Result;
import xiaozhi.modules.pet.dto.ImageGenTaskCreateDTO;
import xiaozhi.modules.pet.service.ImageGenTaskService;
import xiaozhi.modules.pet.vo.ImageGenGalleryVO;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.security.user.SecurityUser;
import xiaozhi.modules.wechat.config.WechatMsgPushProperties;

/**
 * 宠物AI生图控制器。
 *
 * <p>创建任务毫秒级返回（只做落库 + 照片审核提交），生成与审核由异步链路推进，
 * 小程序按 2~3s 轮询查询接口。
 */
@Tag(name = "宠物AI生图")
@RestController
@RequestMapping("/pet/image-gen")
@AllArgsConstructor
public class ImageGenController {

    private final ImageGenTaskService imageGenTaskService;
    private final WechatMsgPushProperties msgPush;

    /** 批测前校验当前登录账号，避免错误账号或未启用审核时上传题卡。 */
    @GetMapping("/evaluation")
    @Operation(summary = "查询当前账号能否执行写真评测")
    @RequiresPermissions("sys:role:normal")
    public Result<Boolean> evaluation() {
        return new Result<Boolean>().ok(canEvaluate(SecurityUser.getUserId()));
    }

    private boolean canEvaluate(Long userId) {
        // 本地调试（跳过微信审核）时放宽 msgpush 与评测有效期限制，仅要求账号已登录
        return imageGenTaskService.isSkipMediaCheck()
                || msgPush.isConfigured() && imageGenTaskService.evaluationActive(userId);
    }

    @PostMapping("/tasks")
    @Operation(summary = "创建AI生图任务")
    @RequiresPermissions("sys:role:normal")
    public Result<ImageGenTaskVO> createTask(@RequestBody @Valid ImageGenTaskCreateDTO dto) {
        Long userId = SecurityUser.getUserId();
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        if (dto.isEvaluation() && !canEvaluate(userId)) {
            throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        }
        return new Result<ImageGenTaskVO>().ok(imageGenTaskService.createTask(
                userId, dto.getPetId(), dto.getPhotoUrl(), dto.getScene(), dto.getRequestId()));
    }

    @GetMapping("/tasks/{taskId}")
    @Operation(summary = "查询AI生图任务状态")
    @RequiresPermissions("sys:role:normal")
    public Result<ImageGenTaskVO> getTask(@PathVariable("taskId") Long taskId) {
        Long userId = SecurityUser.getUserId();
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        return new Result<ImageGenTaskVO>().ok(imageGenTaskService.getTask(userId, taskId));
    }

    @GetMapping("/gallery")
    @Operation(summary = "分页查询AI写真集（按宠物隔离，按天分组倒序，只含成功任务）")
    @RequiresPermissions("sys:role:normal")
    public Result<ImageGenGalleryVO> gallery(
            @RequestParam(value = "petId") String petId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "limit", defaultValue = "10") int limit) {
        Long userId = SecurityUser.getUserId();
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        return new Result<ImageGenGalleryVO>().ok(imageGenTaskService.gallery(userId, petId, page, limit));
    }
}
