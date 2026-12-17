package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;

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

    private ImageGenTaskTransitions() {
    }

    /** 照片审核结论：PENDING→RUNNING（通过）或 PENDING→FAILED（驳回），返回受影响行数。 */
    static int applyPhotoCheck(ImageGenTaskDao dao, Long taskId, boolean pass) {
        UpdateWrapper<ImageGenTaskEntity> wrapper = new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", taskId)
                .eq("status", ImageGenTaskStatus.PENDING.name());
        if (pass) {
            wrapper.set("status", ImageGenTaskStatus.RUNNING.name());
        } else {
            wrapper.set("status", ImageGenTaskStatus.FAILED.name())
                    .set("fail_reason", PHOTO_REJECT_REASON)
                    .set("counted", 0);
        }
        return dao.update(null, wrapper);
    }

    /** 结果图审核结论：REVIEWING→SUCCEEDED+counted=1（通过）或 REVIEWING→FAILED（驳回）。 */
    static int applyResultCheck(ImageGenTaskDao dao, Long taskId, boolean pass) {
        UpdateWrapper<ImageGenTaskEntity> wrapper = new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", taskId)
                .eq("status", ImageGenTaskStatus.REVIEWING.name());
        if (pass) {
            wrapper.set("status", ImageGenTaskStatus.SUCCEEDED.name())
                    .set("counted", 1);
        } else {
            wrapper.set("status", ImageGenTaskStatus.FAILED.name())
                    .set("fail_reason", RESULT_REJECT_REASON)
                    .set("counted", 0);
        }
        return dao.update(null, wrapper);
    }

    /** 首审提交失败：PENDING→FAILED，释放预占（counted 保持 0）。 */
    static int failPending(ImageGenTaskDao dao, Long taskId, String reason) {
        return dao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", taskId)
                .eq("status", ImageGenTaskStatus.PENDING.name())
                .set("status", ImageGenTaskStatus.FAILED.name())
                .set("fail_reason", reason)
                .set("counted", 0));
    }
}
