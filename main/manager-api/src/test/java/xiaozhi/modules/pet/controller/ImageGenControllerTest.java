package xiaozhi.modules.pet.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.utils.MessageUtils;
import xiaozhi.modules.pet.dto.ImageGenTaskCreateDTO;
import xiaozhi.modules.pet.service.ImageGenTaskService;
import xiaozhi.modules.security.user.SecurityUser;
import xiaozhi.modules.wechat.config.WechatMsgPushProperties;

class ImageGenControllerTest {
    @Test
    void expiredBatchCannotSubmitButOrdinaryClientStillWorks() {
        var service = mock(ImageGenTaskService.class);
        var push = mock(WechatMsgPushProperties.class);
        var controller = new ImageGenController(service, push);
        var request = new ImageGenTaskCreateDTO();
        try (var auth = mockStatic(SecurityUser.class); var messages = mockStatic(MessageUtils.class)) {
            auth.when(SecurityUser::getUserId).thenReturn(7L);
            assertThat(controller.evaluation().getData()).isFalse();
            when(push.isConfigured()).thenReturn(true);
            when(service.evaluationActive(7L)).thenReturn(true, false);
            assertThat(controller.evaluation().getData()).isTrue();
            request.setEvaluation(true);
            assertThatThrownBy(() -> controller.createTask(request)).isInstanceOf(RenException.class);
            verify(service, never()).createTask(any(), any(), any(), any(), any());
            request.setEvaluation(false);
            controller.createTask(request);
            verify(service).createTask(7L, null, null, null, null);
        }
    }

    @Test
    void pollAndGalleryStayBoundToTheCaller() {
        var service = mock(ImageGenTaskService.class);
        var controller = new ImageGenController(service, mock(WechatMsgPushProperties.class));
        try (var auth = mockStatic(SecurityUser.class); var messages = mockStatic(MessageUtils.class)) {
            auth.when(SecurityUser::getUserId).thenReturn(7L);
            controller.getTask(11L);
            controller.gallery("pet", 1, 2);
            verify(service).getTask(7L, 11L);
            verify(service).gallery(7L, "pet", 1, 2);
        }
    }
}
