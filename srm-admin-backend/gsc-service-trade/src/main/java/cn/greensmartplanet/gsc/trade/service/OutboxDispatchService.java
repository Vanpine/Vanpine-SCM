package cn.greensmartplanet.gsc.trade.service;

import cn.greensmartplanet.gsc.trade.vo.OutboxDispatchResultVO;

/**
 * Outbox 扫描投递服务 — 领取一批待发送事件并投递 MQ，驱动状态机流转
 *
 * @author gsc
 */
public interface OutboxDispatchService {

    /**
     * 执行一轮扫描投递（供定时任务调用）
     * <p>
     * 流程：回收卡死发送中 → 短事务领取一批 → 事务外逐条投递 → 成功标记已发送 / 失败退避或终态。
     * 投递失败时立即中断并释放剩余领取记录，避免 broker 不可用时把整批都记为失败。
     *
     * @return 本轮处理结果（供日志与告警使用）
     */
    OutboxDispatchResultVO dispatchOnce();
}
