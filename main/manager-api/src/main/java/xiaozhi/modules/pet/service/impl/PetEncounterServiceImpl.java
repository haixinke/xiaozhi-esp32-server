package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.modules.pet.config.NaturalLessonPolicy;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.dao.HatchActionDao;
import xiaozhi.modules.pet.dao.PetEncounterDao;
import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.entity.HatchActionEntity;
import xiaozhi.modules.pet.entity.PetEncounterEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetEncounterRequest;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.vo.PetEncounterVO;
import xiaozhi.modules.pet.vo.PetVO;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 相遇记录与回读实现。白名单校验集中在此，回读按宠物列表批量查询，
 * 首次昵称来自 NICKNAME 动作载荷，后续改名不影响认领书。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PetEncounterServiceImpl implements PetEncounterService {

    private static final Set<String> GIFT_WHITELIST = Set.of("music", "crayon", "shell", "blanket");
    private static final Set<String> TRAIT_WHITELIST = Set.of("活泼", "慢热", "好奇", "温柔");
    private static final int MAX_BEATS = 8;
    private static final int MAX_BEAT_MS = 6000;
    private static final String ACTION_NICKNAME = "NICKNAME";

    private final PetEncounterDao encounterDao;
    private final HatchActionDao hatchActionDao;
    private final PetEggAssetResolver eggAssetResolver;
    private final NaturalLessonPolicy naturalLessonPolicy;
    private final ObjectMapper objectMapper;

    @Override
    public PetEncounterRequest validate(Integer eggIndex, PetEncounterDTO encounter) {
        if (eggIndex == null && encounter == null) {
            return null;
        }
        // 地图版必须同时提供选蛋编号和相遇信息；只传一个字段按参数不合法处理。
        if (eggIndex == null || encounter == null) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        if (!eggAssetResolver.isValidEggIndex(eggIndex)) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        String gift = encounter.getGift();
        if (gift == null || !GIFT_WHITELIST.contains(gift)) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        String trait = encounter.getTrait();
        if (trait == null || !TRAIT_WHITELIST.contains(trait)) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        List<Integer> beats = normalizeBeats(encounter.getBeats());
        return new PetEncounterRequest(eggIndex, gift, trait, beats);
    }

    private List<Integer> normalizeBeats(List<Object> rawBeats) {
        if (rawBeats == null) {
            return List.of();
        }
        if (rawBeats.size() > MAX_BEATS) {
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        }
        List<Integer> beats = new ArrayList<>(rawBeats.size());
        int previous = -1;
        for (int i = 0; i < rawBeats.size(); i++) {
            Object raw = rawBeats.get(i);
            // 仅接受整数毫秒值，拒绝小数、字符串、布尔与 null。
            if (!(raw instanceof Integer) && !(raw instanceof Long) && !(raw instanceof Short) && !(raw instanceof Byte)) {
                throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
            }
            long value = ((Number) raw).longValue();
            if (value < 0 || value > MAX_BEAT_MS) {
                throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
            }
            int ms = (int) value;
            // 非空节拍必须从 0 开始并严格递增。
            if (i == 0 ? ms != 0 : ms <= previous) {
                throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
            }
            beats.add(ms);
            previous = ms;
        }
        return beats;
    }

    @Override
    public PetEncounterEntity save(Long userId, String petId, PetEncounterRequest request) {
        if (request == null) {
            return null;
        }
        PetEncounterEntity entity = new PetEncounterEntity();
        entity.setUserId(userId);
        entity.setPetId(petId);
        entity.setEggIndex(request.eggIndex());
        entity.setEggAssetKey(eggAssetResolver.keyForIndex(request.eggIndex()));
        entity.setGiftType(request.gift());
        entity.setTrait(request.trait());
        entity.setBeats(serializeBeats(request.beats()));
        entity.setMetAt(new Date());
        entity.setCollected(true);
        entity.setCreator(userId);
        encounterDao.insert(entity);
        return entity;
    }

    private String serializeBeats(List<Integer> beats) {
        try {
            return objectMapper.writeValueAsString(beats == null ? List.of() : beats);
        } catch (Exception e) {
            // 白名单整数数组序列化理论上不会失败；失败也不能静默写错误数据。
            log.warn("相遇节拍序列化失败 petId 已脱敏");
            throw new RenException(ErrorCode.PET_ENCOUNTER_INVALID, e);
        }
    }

    @Override
    public void enrich(Long userId, List<PetEntity> pets, List<PetVO> vos) {
        if (pets == null || pets.isEmpty() || vos == null || vos.isEmpty()) {
            return;
        }
        List<String> petIds = new ArrayList<>(pets.size());
        Set<String> seen = new HashSet<>();
        for (PetEntity pet : pets) {
            if (pet != null && pet.getId() != null && seen.add(pet.getId())) {
                petIds.add(pet.getId());
            }
        }
        Map<String, PetEncounterEntity> encounterByPet = new HashMap<>();
        Map<String, String> nicknameByPet = new HashMap<>();
        if (userId != null && !petIds.isEmpty()) {
            List<PetEncounterEntity> rows = encounterDao.selectList(new QueryWrapper<PetEncounterEntity>()
                    .eq("user_id", userId)
                    .in("pet_id", petIds));
            if (rows != null) {
                for (PetEncounterEntity row : rows) {
                    encounterByPet.put(row.getPetId(), row);
                }
            }
            nicknameByPet = loadFirstNicknames(petIds);
        }
        for (int i = 0; i < pets.size() && i < vos.size(); i++) {
            PetEntity pet = pets.get(i);
            PetVO vo = vos.get(i);
            if (pet == null || vo == null) {
                continue;
            }
            PetEncounterEntity row = encounterByPet.get(pet.getId());
            PetEncounterVO encounterVO = row == null ? null : toEncounterVO(row, nicknameByPet.get(pet.getId()));
            vo.setEncounter(encounterVO);
            String eggAssetKey = eggAssetResolver.resolveKey(pet, encounterVO);
            vo.setEggAssetKey(eggAssetKey);
            // 能力字段由开关、宠物状态、来源与蛋图可用性共同决定；批量在内存判断，避免 N+1
            vo.setNaturalLessonEnabled(naturalLessonPolicy.canGenerate(pet, eggAssetKey));
        }
    }

    @Override
    public String resolveEggAssetKey(PetEntity pet) {
        if (pet == null) {
            return null;
        }
        PetEncounterEntity row = null;
        if (pet.getId() != null) {
            row = encounterDao.selectOne(new QueryWrapper<PetEncounterEntity>()
                    .eq("pet_id", pet.getId())
                    .last("limit 1"));
        }
        if (row != null) {
            // 有相遇记录时只按记录中的选蛋编号解析，不用原型默认图覆盖
            return eggAssetResolver.assetKeyForIndex(row.getEggIndex());
        }
        return eggAssetResolver.assetKeyForPrototype(pet.getPrototype());
    }

    @Override
    public String resolveEggAssetUrl(PetEntity pet) {
        return eggAssetResolver.urlForKey(resolveEggAssetKey(pet));
    }

    /** 批量读取每只宠物首次成功的 NICKNAME 动作，并从载荷提取 name 字段。 */
    private Map<String, String> loadFirstNicknames(List<String> petIds) {
        List<HatchActionEntity> actions = hatchActionDao.selectList(new QueryWrapper<HatchActionEntity>()
                .in("pet_id", petIds)
                .eq("action_type", ACTION_NICKNAME)
                .orderByAsc("id"));
        Map<String, String> nicknameByPet = new LinkedHashMap<>();
        if (actions == null) {
            return nicknameByPet;
        }
        for (HatchActionEntity action : actions) {
            if (action == null || action.getPetId() == null || nicknameByPet.containsKey(action.getPetId())) {
                continue;
            }
            // 每个宠物只取最早一条成功起名动作；空载荷仍视为已取到，避免后续同名动作覆盖。
            nicknameByPet.put(action.getPetId(), extractNickname(action.getPayload()));
        }
        return nicknameByPet;
    }

    private String extractNickname(String payload) {
        if (payload == null || payload.isBlank()) {
            return "";
        }
        try {
            JsonNode node = objectMapper.readTree(payload);
            JsonNode nickname = node == null ? null : node.get("nickname");
            return nickname != null && nickname.isTextual() ? nickname.asText() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private PetEncounterVO toEncounterVO(PetEncounterEntity row, String nickname) {
        PetEncounterVO vo = new PetEncounterVO();
        vo.setEggIndex(row.getEggIndex());
        vo.setGift(row.getGiftType());
        vo.setTrait(row.getTrait());
        vo.setBeats(deserializeBeats(row.getBeats()));
        vo.setMetAt(row.getMetAt());
        vo.setCollected(Boolean.TRUE.equals(row.getCollected()));
        vo.setNickname(nickname == null ? "" : nickname);
        // 重逢证号由 02 的 ai_pet_reunion 表提供，本工单先预留空值。
        vo.setCardNo(null);
        return vo;
    }

    private List<Integer> deserializeBeats(String beatsJson) {
        if (beatsJson == null || beatsJson.isBlank()) {
            return List.of();
        }
        try {
            List<Integer> beats = objectMapper.readValue(beatsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, Integer.class));
            return beats == null ? List.of() : beats;
        } catch (Exception e) {
            log.warn("历史相遇节拍解析失败，返回空数组");
            return List.of();
        }
    }
}
