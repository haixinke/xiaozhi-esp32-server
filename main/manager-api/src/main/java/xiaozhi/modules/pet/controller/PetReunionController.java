package xiaozhi.modules.pet.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xiaozhi.common.utils.Result;
import xiaozhi.modules.pet.service.PetReunionService;
import xiaozhi.modules.pet.vo.PetReunionVO;
import xiaozhi.modules.security.user.SecurityUser;

/** 免费宠物重逢只读资格查询（精确路径 /pet/reunion，避开通用宠物详情路由）。 */
@Tag(name = "AI宠物重逢")
@RestController
@RequestMapping("/pet")
@AllArgsConstructor
public class PetReunionController {

    private final PetReunionService petReunionService;

    @GetMapping("/reunion")
    @Operation(summary = "查询重逢资格与饲养员证")
    @RequiresPermissions("sys:role:normal")
    public Result<PetReunionVO> reunion() {
        Long userId = SecurityUser.getUserId();
        return new Result<PetReunionVO>().ok(petReunionService.getReunion(userId));
    }
}
