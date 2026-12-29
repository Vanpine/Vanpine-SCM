package cn.greensmartplanet.gsc.trade.mapper;

import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.projection.OutboxStatsRow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 本地消息事务表（Outbox）Mapper
 * <p>
 * 扫描领取用 {@code FOR UPDATE SKIP LOCKED}（MySQL 8.0.1+）在短事务内认领一批，
 * 多实例并发扫描时各自跳过已被锁定的行，保证同一条事件只会被一个实例领取。
 *
 * @author gsc
 */
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {

    /**
     * 写入待发送事件（幂等）
     * <p>
     * 依赖 uk_biz_event（业务键 + 事件类型）与 uk_event_id 唯一索引：
     * 同一业务事件重复写入时走 ON DUPLICATE KEY UPDATE（不改变任何字段），返回 0。
     *
     * @return 1 新增成功；0 已存在（重复事件）
     */
    int insertOutbox(OutboxEvent event);

    /**
     * 领取一批到期的待发送事件（必须在外层事务内调用）
     * <p>
     * {@code FOR UPDATE SKIP LOCKED}：锁定本次取到的行，其他实例并发扫描时跳过已锁行，
     * 不会领取到同一条事件；锁随事务提交释放。
     */
    List<OutboxEvent> selectClaimable(@Param("limit") int limit);

    /** 将已领取的事件置为「发送中」 */
    int claimByIds(@Param("ids") List<Long> ids);

    /** 发送成功：发送中 → 已发送，记录发送时间 */
    int markSent(@Param("id") Long id);

    /**
     * 发送失败：重试次数 +1；未超上限回到待发送并按退避时间重排，超上限进入失败终态
     * <p>
     * ⚠️ SET 子句按顺序求值：status 必须写在 retry_count 自增之前，
     * 否则 IF 里拿到的是自增后的值，判定会提前一次失败。
     *
     * @param backoffSeconds 本次失败后的退避秒数（下次发送时间 = 数据库 NOW() + 退避）
     */
    int markFailed(@Param("id") Long id,
                   @Param("maxRetry") int maxRetry,
                   @Param("backoffSeconds") long backoffSeconds,
                   @Param("lastError") String lastError);

    /** 释放未尝试发送的领取记录：发送中 → 待发送（不计重试次数） */
    int releaseClaim(@Param("ids") List<Long> ids);

    /**
     * 回收卡死的发送中记录：超过阈值未更新视为发送方已崩溃，回收为待发送并计一次重试
     * <p>
     * 同样注意 SET 顺序：status 在 retry_count 自增之前求值。
     *
     * @param stuckSeconds 卡死判定阈值（update_time 早于数据库 NOW() - 阈值视为卡死）
     */
    int recoverStuck(@Param("stuckSeconds") long stuckSeconds,
                     @Param("maxRetry") int maxRetry,
                     @Param("lastError") String lastError);

    /**
     * 清理超期的已发送事件（物理删除，分批执行）
     *
     * @param retentionDays 保留天数（sent_time 早于数据库 NOW() - 保留天数才清理）
     */
    int deleteSentBefore(@Param("retentionDays") int retentionDays,
                         @Param("limit") int limit);

    /** 运维分页查询事件（按状态/类型/业务键过滤，id 倒序） */
    List<OutboxEvent> selectPage(@Param("status") Integer status,
                                 @Param("eventType") String eventType,
                                 @Param("bizKey") String bizKey,
                                 @Param("offset") int offset,
                                 @Param("limit") int limit);

    /** 运维分页总数 */
    long countPage(@Param("status") Integer status,
                   @Param("eventType") String eventType,
                   @Param("bizKey") String bizKey);

    /** 按状态统计（含待发送最老事件创建时间） */
    OutboxStatsRow selectStats();

    /** 人工重放：失败终态 → 待发送，清空重试次数与上次失败原因 */
    int replayFailed(@Param("id") Long id);
}
