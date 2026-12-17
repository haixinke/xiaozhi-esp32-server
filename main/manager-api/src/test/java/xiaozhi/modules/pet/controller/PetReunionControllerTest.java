package xiaozhi.modules.pet.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.http.MediaType;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pet.dto.PetReunionRedeemDTO;
import xiaozhi.modules.pet.service.HatchActionService;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.vo.PetReunionOfferVO;
import xiaozhi.modules.pet.vo.PetReunionRedeemVO;
import xiaozhi.modules.pet.vo.PetVO;
import org.mockito.ArgumentCaptor;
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
    void exposesRedeemPostRouteAndPermission() throws Exception {
        Method method = PetReunionController.class.getMethod("redeem", PetReunionRedeemDTO.class);
        PostMapping mapping = method.getAnnotation(PostMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/reunion/redeem");
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertThat(permission.value()).containsExactly("sys:role:normal");
    }

    @Test
    void redeemReturnsCardNoAndPet() throws Exception {
        PetReunionService reunionService = mock(PetReunionService.class);
        PetReunionRedeemVO vo = new PetReunionRedeemVO();
        vo.setCardNo("000042");
        PetVO pet = new PetVO();
        pet.setId("pet-new");
        pet.setHatchStatus("EGG");
        vo.setPet(pet);
        when(reunionService.redeem(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.any(PetReunionRedeemDTO.class))).thenReturn(vo);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PetReunionController(reunionService)).build();
        try (MockedStatic<SecurityUser> security = mockStatic(SecurityUser.class)) {
            security.when(SecurityUser::getUserId).thenReturn(7L);
            mvc.perform(post("/pet/reunion/redeem")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"offerId\":\"r1.a.b\",\"index\":0,"
                                    + "\"encounter\":{\"gift\":\"music\",\"trait\":\"活泼\"},"
                                    + "\"targetPetId\":\"hack\",\"source\":\"NFC\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.cardNo").value("000042"))
                    .andExpect(jsonPath("$.data.pet.id").value("pet-new"))
                    .andExpect(jsonPath("$.data.pet.hatchStatus").value("EGG"));
            ArgumentCaptor<PetReunionRedeemDTO> captor = ArgumentCaptor.forClass(PetReunionRedeemDTO.class);
            verify(reunionService).redeem(org.mockito.ArgumentMatchers.eq(7L), captor.capture());
            assertThat(captor.getValue().getOfferId()).isEqualTo("r1.a.b");
            assertThat(captor.getValue().getIndex()).isZero();
        }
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
