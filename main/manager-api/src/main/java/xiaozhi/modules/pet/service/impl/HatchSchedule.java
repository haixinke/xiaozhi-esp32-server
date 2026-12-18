package xiaozhi.modules.pet.service.impl;

import xiaozhi.modules.pet.constant.HatchActionType;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 领养、修炼和破壳共用的孵化时长与奖励上限。 */
final class HatchSchedule {
    private static final int DURATION_MINUTES = 5 * 24 * 60;
    private static final int MAX_ACCELERATION = 60 * 60;
    private static final int DAILY_LIMIT = 2;
    static final List<String> DAILY_ACTIONS = Arrays.stream(HatchActionType.values())
            .filter(type -> !type.oneTime()).map(Enum::name).toList();

    private HatchSchedule() {}

    static int award(HatchActionType type, long dailyCount, int accumulated) {
        if (!type.oneTime() && dailyCount >= DAILY_LIMIT) {
            return 0;
        }
        return Math.min(type.minutes(), Math.max(0, MAX_ACCELERATION - accumulated));
    }

    static Date deadline(Date start, Integer acceleratedMinutes) {
        int minutes = acceleratedMinutes == null ? 0 : Math.min(acceleratedMinutes, MAX_ACCELERATION);
        return new Date(start.getTime() + TimeUnit.MINUTES.toMillis(DURATION_MINUTES - minutes));
    }
}
