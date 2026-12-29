package cn.greensmartplanet.gsc.trade.service;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.trade.entity.Contract;
import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.vo.OutboxEventVO;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;

import java.util.List;

/**
 * 本地消息事务表（Outbox）服务 — 事件写入 / 扫描领取 / 状态流转 / 运维查询与重放
 * <p>
 * 写入与业务事务同库同事务；扫描用短事务领取（FOR UPDATE SKIP LOCKED）后事务外投递，
 * 状态机：0 待发送 → 1 发送中 → 2 已发送；失败按退避回到 0，超上限进 3 失败终态。
 *
 * @author gsc
 */
public interface OutboxEventService {

    /**
     * 记录合同签署事件（必须在合同签署事务内调用，与状态变更同事务）
     * <p>
     * 幂等：同一合同只写一条 CONTRACT_SIGNED 事件（唯一索引兜底，重复写入静默忽略）。
     *
     * @param contract       已变为 signed 的合同
     * @param operatorUserId 触发本次签署的用户ID（写入 create_by）
     */
    void recordContractSigned(Contract contract, Long operatorUserId);

    /**
     * 扫描领取一批到期的待发送事件（短事务：SELECT FOR UPDATE SKIP LOCKED + 置发送中）
     * <p>
     * 多实例并发安全：行锁保证同一条事件只会被一个实例领取，锁随事务提交释放。
     *
     * @param limit 单批上限
     * @return 已置为发送中的事件（含载荷与当前重试次数）
     */
    List<OutboxEvent> claimBatch(int limit);

    /** 发送成功：发送中 → 已发送（记录发送时间） */
    void markSent(Long id);

    /**
     * 发送失败：重试次数 +1，未超上限按退避时间重排，超上限进入失败终态
     *
     * @param event 本次领取时的事件快照（用于读取当前重试次数）
     * @param error 失败原因（截断后落库）
     */
    void markFailed(OutboxEvent event, String error);

    /** 释放未尝试发送的领取记录（发送中 → 待发送，不计重试次数） */
    void releaseClaim(List<Long> ids);

    /** 回收卡死的发送中记录（疑似发送方崩溃），返回回收条数 */
    int recoverStuck();

    /** 运维分页查询事件 */
    PageResult<OutboxEventVO> page(int pageNum, int pageSize, Integer status, String eventType, String bizKey);

    /** 状态统计（含待发送最老事件年龄） */
    OutboxStatsVO stats();

    /**
     * 人工重放失败终态事件：重置为待发送并清空重试计数
     *
     * @throws cn.greensmartplanet.gsc.common.exception.BizException 事件不存在或状态不允许重放
     */
    void replay(Long id);

    /** 清理超期的已发送事件，返回删除条数 */
    int cleanupSent();
}
