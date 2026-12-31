package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import xiaozhi.modules.pet.constant.ImageGenFailure;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.wechat.service.MediaCheckResult;

/**
 * AI生图任务状态机条件迁移。
 *
 * <p>所有迁移均带当前状态条件：重复、乱序、迟到的回调或执行结果影响行数为 0，
 * 不重复生成、不计次也不重复释放配额，保证终态不可逆。
 */
final class ImageGenTaskTransitions {

    static final String PHOTO_REJECT_REASON = "图片未通过审核，换一张试试";
    static final String RESULT_REJECT_REASON = "生成内容未通过审核，请重试";
    static final String CHECK_SUBMIT_FAIL_REASON = "照片审核提交失败，请稍后重试";
    private static final String CHECK_ERROR_REASON = "图片审核异常，请稍后重试";

    private ImageGenTaskTransitions() {
    }

    /** 照片审核结论：仅通过时触发生成，其余释放预占。 */
    static int applyPhotoCheck(ImageGenTaskDao dao, Long taskId, MediaCheckResult result) {
        return switch (result) {
            case PASS -> dao.update(null, from(taskId, ImageGenTaskStatus.PENDING)
                    .set("status", ImageGenTaskStatus.RUNNING.name()));
            case RISKY -> failPending(dao, taskId, PHOTO_REJECT_REASON, ImageGenFailure.INPUT_REJECTED);
            case REVIEW -> failPending(dao, taskId, PHOTO_REJECT_REASON, ImageGenFailure.INPUT_REVIEW);
            case ERROR -> failPending(dao, taskId, CHECK_ERROR_REASON, ImageGenFailure.CHECK_ERROR);
        };
    }

    /** 结果图审核结论：仅通过时交付并计入配额。 */
    static int applyResultCheck(ImageGenTaskDao dao, Long taskId, MediaCheckResult result) {
        UpdateWrapper<ImageGenTaskEntity> reviewing = from(taskId, ImageGenTaskStatus.REVIEWING);
        return switch (result) {
            case PASS -> dao.update(null, reviewing
                    .set("status", ImageGenTaskStatus.SUCCEEDED.name())
                    .set("counted", 1));
            case RISKY -> fail(dao, reviewing, RESULT_REJECT_REASON, ImageGenFailure.OUTPUT_REJECTED);
            case REVIEW -> fail(dao, reviewing, RESULT_REJECT_REASON, ImageGenFailure.OUTPUT_REVIEW);
            case ERROR -> fail(dao, reviewing, CHECK_ERROR_REASON, ImageGenFailure.CHECK_ERROR);
        };
    }

    /** 首审提交失败或收到不通过的回调，释放预占。 */
    static int failPending(ImageGenTaskDao dao, Long taskId, String reason, ImageGenFailure code) {
        return fail(dao, from(taskId, ImageGenTaskStatus.PENDING), reason, code);
    }

    private static UpdateWrapper<ImageGenTaskEntity> from(Long taskId, ImageGenTaskStatus status) {
        return new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", taskId)
                .eq("status", status.name());
    }

    private static int fail(ImageGenTaskDao dao, UpdateWrapper<ImageGenTaskEntity> wrapper,
            String reason, ImageGenFailure code) {
        return dao.update(null, wrapper
                .set("status", ImageGenTaskStatus.FAILED.name())
                .set("fail_reason", reason)
                .set("failure_code", code.name())
                .set("counted", 0));
    }
}
