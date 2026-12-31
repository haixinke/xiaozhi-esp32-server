package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.wechat.service.MediaCheckResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 两阶段审核错误与安全拦截不可混计。 */
class ImageGenTaskTransitionsTest {

    @ParameterizedTest
    @CsvSource({
            "true, ERROR, CHECK_ERROR",
            "false, ERROR, CHECK_ERROR",
            "true, REVIEW, INPUT_REVIEW",
            "false, REVIEW, OUTPUT_REVIEW",
            "true, RISKY, INPUT_REJECTED",
            "false, RISKY, OUTPUT_REJECTED"
    })
    void classifyBothStages(boolean input, MediaCheckResult result, String expected) {
        ImageGenTaskDao dao = mock(ImageGenTaskDao.class);
        if (input) {
            ImageGenTaskTransitions.applyPhotoCheck(dao, 1L, result);
        } else {
            ImageGenTaskTransitions.applyResultCheck(dao, 1L, result);
        }

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(dao).update(isNull(), captor.capture());
        UpdateWrapper<?> update = captor.getValue();
        assertThat(update.getSqlSegment()).contains("status =");
        assertThat(update.getSqlSet()).contains("failure_code");
        assertThat(update.getParamNameValuePairs()).containsValue(expected).containsValue(0)
                .containsValue(input ? "PENDING" : "REVIEWING").containsValue("FAILED");
        if (result == MediaCheckResult.ERROR) {
            assertThat(update.getParamNameValuePairs())
                    .doesNotContainValue(ImageGenTaskTransitions.PHOTO_REJECT_REASON)
                    .doesNotContainValue(ImageGenTaskTransitions.RESULT_REJECT_REASON);
        }
    }

    @Test
    void expiredOrUnidentifiedCallbacksAreNeverApplied() {
        ImageGenCallbackCache cache = new ImageGenCallbackCache(-1);
        cache.remember("", MediaCheckResult.PASS);
        assertThat(cache.poll("")).isNull();
        for (int i = 0; i < 70; i++) {
            cache.remember("expired-" + i, MediaCheckResult.PASS);
        }
        assertThat(cache.poll("expired-0")).isNull();
        assertThat(cache.poll("expired-69")).isNull();
    }

    @Test
    void firstEarlyErrorCannotBeOverwrittenByPass() {
        ImageGenCallbackCache cache = new ImageGenCallbackCache();
        cache.remember("early", MediaCheckResult.ERROR);
        cache.remember("early", MediaCheckResult.PASS);
        assertThat(cache.poll("early")).isEqualTo(MediaCheckResult.ERROR);
        assertThat(cache.poll("early")).isNull();
    }
}
