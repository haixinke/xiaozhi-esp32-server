package xiaozhi.modules.pet.service;

import java.util.List;

/**
 * 校验并规范化后的相遇参数，只包含服务端白名单字段。
 */
public record PetEncounterRequest(int eggIndex, String gift, String trait, List<Integer> beats) {
}
