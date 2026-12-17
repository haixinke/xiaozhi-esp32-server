package xiaozhi.modules.pet.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pet.service.HatchActionService;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.vo.PetReunionOfferVO;
import xiaozhi.modules.pet.vo.PetReunionVO;
import xiaozhi.modules.security.user.SecurityUser;

class PetReunionControllerTest {

    @BeforeAll
    static void messages() {
        MessageSourceMockSupport.install();
    }

    @Test
    void exposesExactGetRouteAndPermission() throws Exception {
        Method method = PetReunionController.class.getMethod("reunion");
        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/reunion");
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertThat(permission.value()).containsExactly("sys:role:normal");
    }

    @Test
    void exactPathWinsOverPetDetailRoute() throws Exception {
        PetService petService = mock(PetService.class);
        PetReunionService reunionService = mock(PetReunionService.class);
        PetReunionVO vo = new PetReunionVO();
        PetReunionOfferVO offer = new PetReunionOfferVO();
        offer.setOfferId("r1.abc.def");
        offer.setKind("virtual");
        offer.setPetId("pet-1");
        vo.setOffer(offer);
        when(reunionService.getReunion(7L)).thenReturn(vo);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new PetController(petService, mock(HatchActionService.class)),
                new PetReunionController(reunionService)).build();
        try (MockedStatic<SecurityUser> security = mockStatic(SecurityUser.class)) {
            security.when(SecurityUser::getUserId).thenReturn(7L);
            mvc.perform(get("/pet/reunion"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.offer.kind").value("virtual"))
                    .andExpect(jsonPath("$.data.offer.petId").value("pet-1"))
                    .andExpect(jsonPath("$.data.cardNo").doesNotExist());
            verify(reunionService).getReunion(7L);
        }
    }
}
