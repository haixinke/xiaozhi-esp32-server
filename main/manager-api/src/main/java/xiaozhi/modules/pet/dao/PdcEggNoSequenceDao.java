package xiaozhi.modules.pet.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * NFC 蛋宝宝全局编号序列 DAO。
 *
 * <p>序列表 {@code pdc_egg_no_sequence} 为单行（id 恒为 1）。发号通过在领取事务内
 * {@code SELECT ... FOR UPDATE} 锁住该行，读取当前 next_no 后立即 +1 写回，
 * 使跨用户并发领取按同一行锁排序，保证编号唯一且按成功领取顺序连续。
 * 整笔领取事务失败时，next_no 的递增值随事务一并回滚，编号不被占用。
 */
@Mapper
public interface PdcEggNoSequenceDao {

    /**
     * 在当前事务内锁住唯一序列行并返回下一个待分配编号。
     * 与 {@link #incrementNext()} 必须同事务成对调用，先读后写。
     *
     * @return 本次领取应分配的编号（首次调用返回 1）
     */
    @Select("SELECT next_no FROM pdc_egg_no_sequence WHERE id = 1 FOR UPDATE")
    Integer nextForUpdate();

    /**
     * 将序列推进一位（next_no = next_no + 1），在 {@link #nextForUpdate()} 之后调用。
     * 行锁已由 nextForUpdate 持有，此更新在同事务内生效，失败随事务回滚。
     */
    @Update("UPDATE pdc_egg_no_sequence SET next_no = next_no + 1 WHERE id = 1")
    int incrementNext();
}
