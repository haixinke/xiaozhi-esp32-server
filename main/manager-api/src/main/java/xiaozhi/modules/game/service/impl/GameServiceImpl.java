package xiaozhi.modules.game.service.impl;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;

import lombok.AllArgsConstructor;
import xiaozhi.common.constant.Constant;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.page.PageData;
import xiaozhi.common.service.impl.BaseServiceImpl;
import xiaozhi.common.utils.ConvertUtils;
import xiaozhi.modules.game.dao.GameDao;
import xiaozhi.modules.game.dto.GameDTO;
import xiaozhi.modules.game.entity.GameEntity;
import xiaozhi.modules.game.enums.GameCategoryEnum;
import xiaozhi.modules.game.enums.GameEntranceEnum;
import xiaozhi.modules.game.service.GameService;
import xiaozhi.modules.game.vo.GameVO;
import xiaozhi.modules.sys.service.SysDictDataService;
import xiaozhi.modules.sys.vo.SysDictDataItem;

/**
 * 游戏配置 Service 实现。
 * 校验规则：game_type 必须在 GAME_TYPE 字典中存在、entrances 非空且全在枚举内、
 * earn_stars/consume_stars/daily_limit 非负，且 earn_stars 与 consume_stars 互斥（不得同时大于零）。
 */
@Service
@AllArgsConstructor
public class GameServiceImpl extends BaseServiceImpl<GameDao, GameEntity> implements GameService {

    private final SysDictDataService sysDictDataService;

    /**
     * 原生保留类型：一起画、听你说与草地寻蛋走小程序原生页面，
     * 只允许配置为内部游戏，防止被改为外部链接跳转后破坏存量体验
     */
    private static final Set<String> INTERNAL_ONLY_GAME_TYPES = Set.of("DRAW_TOGETHER", "LISTEN_TO_YOU", "GRASS_FIND_EGG");

    @Override
    public PageData<GameVO> page(Map<String, Object> params) {
        IPage<GameEntity> page = baseDao.selectPage(getPage(params, "id", true), getWrapper(params));
        return getPageData(page, GameVO.class);
    }

    private QueryWrapper<GameEntity> getWrapper(Map<String, Object> params) {
        String gameType = (String) params.get("gameType");
        QueryWrapper<GameEntity> wrapper = new QueryWrapper<>();
        wrapper.like(StringUtils.isNotBlank(gameType), "game_type", gameType);
        return wrapper;
    }

    @Override
    public GameVO get(Long id) {
        GameEntity entity = baseDao.selectById(id);
        if (entity == null) {
            throw new RenException(ErrorCode.GAME_NOT_FOUND);
        }
        return ConvertUtils.sourceToTarget(entity, GameVO.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void save(GameDTO dto) {
        // 旧客户端新增时不携带分类：缺省按内部游戏处理（存量与旧版兼容约定）
        applyCategoryDefaults(dto, null);
        validate(dto);
        // 同 game_type 只允许一条配置；DB 层由 uk_ai_game_game_type 唯一索引兜底
        ensureGameTypeUnique(dto.getGameType(), null);
        GameEntity entity = ConvertUtils.sourceToTarget(dto, GameEntity.class);
        try {
            insert(entity);
        } catch (DuplicateKeyException e) {
            // 并发场景：前置 count 检查后、insert 前另一事务抢先提交，由唯一索引兜底，转业务码
            throw new RenException(ErrorCode.GAME_TYPE_ALREADY_EXISTS);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(GameDTO dto) {
        // 目标行必须存在，避免 updateById 静默 0 行影响返回成功
        GameEntity existing = baseDao.selectById(dto.getId());
        if (existing == null) {
            throw new RenException(ErrorCode.GAME_NOT_FOUND);
        }
        // 旧客户端更新时不携带分类：保留该记录已保存的分类与链接
        applyCategoryDefaults(dto, existing);
        validate(dto);
        // 编辑场景允许 game_type 保持原值，需排除自身 id
        ensureGameTypeUnique(dto.getGameType(), dto.getId());
        GameEntity entity = ConvertUtils.sourceToTarget(dto, GameEntity.class);
        try {
            updateById(entity);
        } catch (DuplicateKeyException e) {
            // 并发场景：前置 count 检查后、update 前另一事务抢先提交，由唯一索引兜底，转业务码
            throw new RenException(ErrorCode.GAME_TYPE_ALREADY_EXISTS);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        deleteById(id);
    }

    @Override
    public List<GameVO> listEnabled(String entrance) {
        QueryWrapper<GameEntity> wrapper = new QueryWrapper<>();
        // 只返回启用游戏，停用配置不对小程序暴露
        wrapper.eq("status", 1);
        // 按入口过滤：FIND_IN_SET 精确匹配逗号分隔列表中的某一项，
        // 避免 LIKE 把 "NOTE" 误匹配到未来可能存在的 "NOTE_XXX" 之类的前缀 code
        wrapper.apply(StringUtils.isNotBlank(entrance), "FIND_IN_SET({0}, entrances)", entrance);
        wrapper.orderByAsc("id");
        List<GameEntity> entities = baseDao.selectList(wrapper);
        List<GameVO> list = ConvertUtils.sourceToTarget(entities, GameVO.class);
        fillGameTypeName(list);
        return list;
    }

    /**
     * 用字典 GAME_TYPE 的 dict_label 填充游戏类型显示名；字典里查不到的 code 回落显示原始值，
     * 这样即使运营删掉某个小类，小程序弹层仍能展示原始 code 而不是空白（与小物件类型翻译同一约定）。
     */
    private void fillGameTypeName(List<GameVO> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Map<String, String> labelByValue = new HashMap<>();
        List<SysDictDataItem> dictItems = sysDictDataService
                .getDictDataByType(Constant.DictType.GAME_TYPE.getValue());
        if (dictItems != null) {
            for (SysDictDataItem item : dictItems) {
                if (item.getKey() != null) {
                    labelByValue.put(item.getKey(), item.getName());
                }
            }
        }
        list.forEach(vo -> vo.setGameTypeName(labelByValue.getOrDefault(vo.getGameType(), vo.getGameType())));
    }

    /**
     * 校验同一 game_type 不允许存在多条配置。
     * DB 层已由 uk_ai_game_game_type 唯一索引兜底，此处前置拦截以返回友好错误码；
     * excludeId 用于 update 场景排除自身，避免误判。
     */
    private void ensureGameTypeUnique(String gameType, Long excludeId) {
        QueryWrapper<GameEntity> wrapper = new QueryWrapper<>();
        wrapper.eq("game_type", gameType);
        wrapper.ne(excludeId != null, "id", excludeId);
        Long count = baseDao.selectCount(wrapper);
        if (count > 0) {
            throw new RenException(ErrorCode.GAME_TYPE_ALREADY_EXISTS);
        }
    }

    /**
     * 解析并应用游戏分类的缺省规则，在 validate 之前调用。
     * 新增缺省 INTERNAL（旧客户端不携带分类）；更新缺省保留记录已保存的分类与链接，
     * 避免旧客户端更新时把分类重置掉。显式保存为内部游戏时清空跳转链接，
     * 内部游戏的 jump_url 恒为 NULL，防止脏数据残留。
     * 分类相关的完整校验（外链 HTTPS、零结算、内置类型保护）在 validateCategory 中执行。
     */
    private void applyCategoryDefaults(GameDTO dto, GameEntity existing) {
        if (StringUtils.isBlank(dto.getGameCategory())) {
            if (existing != null) {
                // 更新缺省：沿用已保存分类，并保留其链接
                dto.setGameCategory(existing.getGameCategory());
                if (dto.getJumpUrl() == null) {
                    dto.setJumpUrl(existing.getJumpUrl());
                }
            } else {
                // 新增缺省：按内部游戏处理
                dto.setGameCategory(GameCategoryEnum.INTERNAL.name());
            }
        }
        // 旧客户端更新时可能显式回传 EXTERNAL 却不携带链接：与缺省分类同一保留哲学，
        // 链接为空白（null 或纯空白字符）时沿用已保存链接，再交给 validate 校验有效值；
        // 新增无存量链接可保留，仍会在 validateCategory 因缺链接被拒
        if (existing != null && GameCategoryEnum.EXTERNAL.name().equals(dto.getGameCategory())
                && StringUtils.isBlank(dto.getJumpUrl())) {
            dto.setJumpUrl(existing.getJumpUrl());
        }
        // 显式内部游戏：清空跳转链接
        if (GameCategoryEnum.INTERNAL.name().equals(dto.getGameCategory())) {
            dto.setJumpUrl(null);
        }
    }

    /**
     * 统一校验 save/update 的业务规则。
     * game_type 必须在 GAME_TYPE 字典中存在，防止配置指向无效类型；
     * entrances 至少一项且全在 GameEntranceEnum 内，保证投放位置合法；
     * 三个数值字段非负，保持配置语义正确。
     */
    private void validate(GameDTO dto) {
        // 校验 game_type 在 GAME_TYPE 字典中存在
        List<SysDictDataItem> dictItems = sysDictDataService.getDictDataByType(Constant.DictType.GAME_TYPE.getValue());
        boolean typeExists = dictItems.stream()
                .anyMatch(item -> item.getKey().equals(dto.getGameType()));
        if (!typeExists) {
            throw new RenException(ErrorCode.GAME_TYPE_NOT_EXIST);
        }

        // 校验游戏分类合法（缺省值已在 applyCategoryDefaults 解析，此处只拦显式传入的未知分类）
        validateCategory(dto);

        // 校验 entrances 非空且全在枚举内
        if (StringUtils.isBlank(dto.getEntrances())) {
            throw new RenException(ErrorCode.GAME_ENTRANCE_REQUIRED);
        }
        String[] entranceArr = dto.getEntrances().split(",");
        for (String entrance : entranceArr) {
            if (!GameEntranceEnum.codes().contains(entrance.trim())) {
                throw new RenException(ErrorCode.GAME_ENTRANCE_INVALID, entrance);
            }
        }

        // 校验数值字段非负
        if (dto.getEarnStars() != null && dto.getEarnStars() < 0) {
            throw new RenException(ErrorCode.GAME_EARN_STARS_NEGATIVE);
        }
        if (dto.getConsumeStars() != null && dto.getConsumeStars() < 0) {
            throw new RenException(ErrorCode.GAME_CONSUME_STARS_NEGATIVE);
        }
        if (dto.getDailyLimit() != null && dto.getDailyLimit() < 0) {
            throw new RenException(ErrorCode.GAME_DAILY_LIMIT_NEGATIVE);
        }

        // 校验奖励与消费互斥：同一游戏只能赚星或扣星，两者同时为正说明配置语义矛盾；
        // 双零为合法免费游戏。null 视为 0（与 @NotNull 缺省值兼容），负数已被上方规则拦截
        int earn = dto.getEarnStars() == null ? 0 : dto.getEarnStars();
        int consume = dto.getConsumeStars() == null ? 0 : dto.getConsumeStars();
        if (earn > 0 && consume > 0) {
            throw new RenException(ErrorCode.GAME_EARN_CONSUME_CONFLICT);
        }
    }

    /**
     * 校验游戏分类取值合法，并按分类应用外部游戏的完整规则：
     * 外部游戏必须携带合法的 HTTPS 跳转链接（保留查询参数与锚点，落库存储去除首尾空白后的地址），
     * 且星星奖励、扣费、每日上限必须均为 0（外部 H5 不走蛋宝宝结算，违规写入一律拒绝而非静默清零）；
     * 一起画/听你说/草地寻蛋为原生保留类型，只允许内部游戏。
     */
    private void validateCategory(GameDTO dto) {
        if (!GameCategoryEnum.codes().contains(dto.getGameCategory())) {
            throw new RenException(ErrorCode.GAME_CATEGORY_INVALID, dto.getGameCategory());
        }

        boolean external = GameCategoryEnum.EXTERNAL.name().equals(dto.getGameCategory());

        // 原生保留类型保护：一起画/听你说/草地寻蛋仅允许内部游戏
        if (external && INTERNAL_ONLY_GAME_TYPES.contains(dto.getGameType())) {
            throw new RenException(ErrorCode.GAME_RESERVED_TYPE_INTERNAL_ONLY);
        }

        if (!external) {
            return;
        }

        // 外部游戏必须配置跳转链接
        String jumpUrl = dto.getJumpUrl();
        if (StringUtils.isBlank(jumpUrl)) {
            throw new RenException(ErrorCode.GAME_JUMP_URL_REQUIRED);
        }
        // 去除首尾空白后落库；查询参数与锚点属于合法配置，需完整保留
        String trimmed = jumpUrl.trim();
        if (!isValidExternalJumpUrl(trimmed)) {
            throw new RenException(ErrorCode.GAME_JUMP_URL_INVALID);
        }
        dto.setJumpUrl(trimmed);

        // 外部游戏免费、不限次、无星星奖励：拒绝非零结算配置而非静默改写，避免运营误以为已生效
        int earn = dto.getEarnStars() == null ? 0 : dto.getEarnStars();
        int consume = dto.getConsumeStars() == null ? 0 : dto.getConsumeStars();
        int limit = dto.getDailyLimit() == null ? 0 : dto.getDailyLimit();
        if (earn != 0 || consume != 0 || limit != 0) {
            throw new RenException(ErrorCode.GAME_EXTERNAL_SETTLEMENT_FORBIDDEN);
        }
    }

    /**
     * 校验外部游戏跳转链接：必须是含有效主机名的完整 HTTPS URL，且不能嵌入用户名或密码。
     * userinfo 在部分客户端会被隐藏显示，易被用于钓鱼伪装，一律拒绝；
     * 合法查询参数与片段原样保留（域名准入由微信业务域名控制，此处只校验格式）。
     */
    private boolean isValidExternalJumpUrl(String url) {
        final URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (StringUtils.isBlank(uri.getHost())) {
            return false;
        }
        // 拒绝 https://user:pass@host 形式的内嵌凭证
        return uri.getUserInfo() == null;
    }
}
