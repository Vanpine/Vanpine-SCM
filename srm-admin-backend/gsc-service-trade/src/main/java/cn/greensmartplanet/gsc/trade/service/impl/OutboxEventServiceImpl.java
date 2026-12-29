package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.common.enums.ContractStatus;
import cn.greensmartplanet.gsc.common.event.ContractConfirmedPayload;
import cn.greensmartplanet.gsc.common.exception.BizException;
import cn.greensmartplanet.gsc.common.exception.ErrorCode;
import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.trade.entity.Contract;
import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.mapper.OutboxEventMapper;
import cn.greensmartplanet.gsc.trade.projection.OutboxStatsRow;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.vo.OutboxEventVO;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 本地消息事务表（Outbox）服务实现
 * <p>
 * 写入：合同签署事务内同库落事件，保证「状态变更」与「事件落库」原子性。
 * 扫描：短事务领取（FOR UPDATE SKIP LOCKED）→ 事务外投递 MQ → 逐条更新状态。
 * 运维：分页查询、状态统计、失败终态人工重放、超期已发送事件清理。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxEventServiceImpl implements OutboxEventService {

    /** last_error 落库最大长度，与建表 DDL 的 VARCHAR(512) 一致 */
    private static final int LAST_ERROR_MAX_LENGTH = 512;
    /** 运维分页单页上限，防止大页拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    private final OutboxEventMapper outboxEventMapper;
    private final ObjectMapper objectMapper;

    /**
     * 记录合同签署事件（必须在签署事务内调用，与状态变更同事务）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordContractSigned(Contract contract, Long operatorUserId) {
        // 1. 仅已签署合同才写事件（状态不符说明调用方逻辑有误，直接忽略，不影响主流程）
        if (contract == null || contract.getId() == null
                || !ContractStatus.SIGNED.getCode().equals(contract.getStatus())) {
            return;
        }
        // 2. 组装事件载荷：字段与交付域消费契约一致（消费侧仍会重查合同校验状态，不信任载荷）
        ContractConfirmedPayload payload = new ContractConfirmedPayload(
                contract.getId(), contract.getInquiryId(), contract.getQuantity(), contract.getAmount(),
                contract.getCurrency() != null ? contract.getCurrency() : "CNY",
                contract.getDeliveryTerms(), contract.getDeliveryPlace(), contract.getDeliveryDate(),
                contract.getBuyerTenantId(), contract.getSupplierTenantId(), contract.getCreateBy());
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            // 载荷序列化失败不能吞：事件写不进去等于消息永久丢失，必须让签署事务回滚
            log.error("合同签署事件载荷序列化失败: contractId={}", contract.getId(), e);
            throw new BizException(ErrorCode.INTERNAL_ERROR);
        }
        // 3. 组装待发送事件：eventId 由合同ID 确定性生成，重试与重放沿用同一个 messageId
        OutboxEvent event = OutboxEvent.builder()
                .tenantId(contract.getBuyerTenantId())
                .eventType(OutboxEvent.EVENT_TYPE_CONTRACT_SIGNED)
                .bizKey(OutboxEvent.CONTRACT_BIZ_KEY_PREFIX + contract.getId())
                .aggregateId(contract.getId())
                .eventId(OutboxEvent.CONTRACT_EVENT_ID_PREFIX + contract.getId())
                .payload(payloadJson)
                .status(OutboxEvent.STATUS_PENDING)
                .retryCount(0)
                .createBy(operatorUserId != null ? operatorUserId : contract.getCreateBy())
                .build();
        // 4. 同事务写入：uk_biz_event / uk_event_id 唯一索引兜底幂等，重复写入不产生新行
        //    注意不能依赖受影响行数判断是否重复：Connector/J 默认开启 CLIENT_FOUND_ROWS，
        //    重复冲突时返回 1 而非 0，只能以唯一索引为准
        outboxEventMapper.insertOutbox(event);
        log.info("合同签署事件已写入 Outbox（唯一索引保证幂等）: contractId={}, eventId={}",
                contract.getId(), event.getEventId());
    }

    /**
     * 扫描领取一批到期的待发送事件（短事务）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<OutboxEvent> claimBatch(int limit) {
        // 1. 行锁领取：FOR UPDATE SKIP LOCKED 让并发扫描的实例自动跳过已锁行
        List<OutboxEvent> events = outboxEventMapper.selectClaimable(limit);
        if (events.isEmpty()) {
            return events;
        }
        // 2. 置为发送中：行锁随本事务提交释放，其他实例不会再领取同一条事件
        List<Long> ids = events.stream().map(OutboxEvent::getId).toList();
        outboxEventMapper.claimByIds(ids);
        return events;
    }

    /** 发送成功：发送中 → 已发送 */
    @Override
    public void markSent(Long id) {
        int n = outboxEventMapper.markSent(id);
        if (n == 0) {
            // 正常不会发生：记录由本实例持有行级认领，状态应仍为发送中；日志便于排查异常并发
            log.warn("Outbox 标记已发送未命中（状态已变更）: id={}", id);
        }
    }

    /** 发送失败：重试次数 +1，未超上限按退避时间重排，超上限进入失败终态 */
    @Override
    public void markFailed(OutboxEvent event, String error) {
        // 1. 计算本次失败后的重试次数与退避秒数（与 SQL 内 retry_count + 1 的判定口径一致）
        int current = event.getRetryCount() != null ? event.getRetryCount() : 0;
        int nextRetry = current + 1;
        long backoffSeconds = backoffSeconds(nextRetry);
        String safeError = truncate(error, LAST_ERROR_MAX_LENGTH);
        // 2. 落库：SQL 内 IF 判定未超上限回到待发送并按退避重排，超上限置失败终态
        outboxEventMapper.markFailed(event.getId(), SystemConstants.OUTBOX_MAX_RETRY, backoffSeconds, safeError);
        // 3. 日志分级：进入终态打 error（需人工介入），仍在重试打 warn
        if (nextRetry >= SystemConstants.OUTBOX_MAX_RETRY) {
            log.error("Outbox 事件发送失败并进入失败终态（需人工重放）: id={}, eventType={}, bizKey={}, retryCount={}, error={}",
                    event.getId(), event.getEventType(), event.getBizKey(), nextRetry, safeError);
        } else {
            log.warn("Outbox 事件发送失败，{} 秒后重试: id={}, eventType={}, bizKey={}, retryCount={}, error={}",
                    backoffSeconds, event.getId(), event.getEventType(), event.getBizKey(), nextRetry, safeError);
        }
    }

    /** 释放未尝试发送的领取记录（发送中 → 待发送，不计重试次数） */
    @Override
    public void releaseClaim(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        outboxEventMapper.releaseClaim(ids);
    }

    /** 回收卡死的发送中记录：超过阈值未更新视为发送方已崩溃，按一次重试回收 */
    @Override
    public int recoverStuck() {
        int n = outboxEventMapper.recoverStuck(
                SystemConstants.OUTBOX_SENDING_TIMEOUT_SECONDS,
                SystemConstants.OUTBOX_MAX_RETRY,
                "发送中超时回收（疑似发送方崩溃或发送阻塞）");
        if (n > 0) {
            log.warn("Outbox 回收卡死的发送中事件: count={}", n);
        }
        return n;
    }

    /** 运维分页查询事件 */
    @Override
    public PageResult<OutboxEventVO> page(int pageNum, int pageSize, Integer status, String eventType, String bizKey) {
        // 1. 分页参数收敛到合法范围，避免负数 offset 或超大页
        int page = Math.max(pageNum, 1);
        int size = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        int offset = (page - 1) * size;
        // 2. 查询总数与当前页（总数 0 时不再查列表）
        long total = outboxEventMapper.countPage(status, eventType, bizKey);
        List<OutboxEventVO> records = total == 0
                ? List.of()
                : outboxEventMapper.selectPage(status, eventType, bizKey, offset, size)
                        .stream().map(this::toVO).toList();
        // 3. 组装分页结果
        return PageResult.of(records, total, page, size);
    }

    /** 状态统计（含待发送最老事件年龄） */
    @Override
    public OutboxStatsVO stats() {
        OutboxStatsRow row = outboxEventMapper.selectStats();
        if (row == null) {
            return OutboxStatsVO.builder()
                    .pendingCount(0L).sendingCount(0L).sentCount(0L).failedCount(0L)
                    .build();
        }
        return OutboxStatsVO.builder()
                .pendingCount(row.getPendingCount())
                .sendingCount(row.getSendingCount())
                .sentCount(row.getSentCount())
                .failedCount(row.getFailedCount())
                .oldestPendingTime(row.getOldestPendingTime())
                .oldestPendingSeconds(row.getOldestPendingSeconds())
                .build();
    }

    /** 人工重放失败终态事件：重置为待发送并清空重试计数 */
    @Override
    public void replay(Long id) {
        // 1. 条件更新：仅失败终态（status=3）可重放，由 SQL WHERE 保证并发安全
        int n = outboxEventMapper.replayFailed(id);
        if (n > 0) {
            log.info("Outbox 失败事件已重放: id={}", id);
            return;
        }
        // 2. 未命中：区分「不存在」与「状态不允许」给出明确错误
        OutboxEvent event = outboxEventMapper.selectById(id);
        if (event == null) {
            throw new BizException(ErrorCode.OUTBOX_EVENT_NOT_FOUND);
        }
        throw new BizException(ErrorCode.OUTBOX_REPLAY_STATUS_INVALID);
    }

    /** 清理超期的已发送事件，返回删除条数 */
    @Override
    public int cleanupSent() {
        int total = 0;
        int deleted;
        // 分批删除，避免一次删太多造成长事务/锁表
        do {
            deleted = outboxEventMapper.deleteSentBefore(
                    SystemConstants.OUTBOX_SENT_RETENTION_DAYS,
                    SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE);
            total += deleted;
        } while (deleted >= SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE);
        if (total > 0) {
            log.info("Outbox 已发送事件清理完成: deleted={}", total);
        }
        return total;
    }

    /**
     * 第 N 次失败后的退避秒数：下标越界按最后一项（30 分钟）兜底
     */
    private long backoffSeconds(int retryCount) {
        int index = Math.min(Math.max(retryCount - 1, 0),
                SystemConstants.OUTBOX_RETRY_BACKOFF_SECONDS.length - 1);
        return SystemConstants.OUTBOX_RETRY_BACKOFF_SECONDS[index];
    }

    /** 实体转运维 VO，补充状态中文描述 */
    private OutboxEventVO toVO(OutboxEvent e) {
        return OutboxEventVO.builder()
                .id(e.getId())
                .tenantId(e.getTenantId())
                .eventType(e.getEventType())
                .bizKey(e.getBizKey())
                .aggregateId(e.getAggregateId())
                .eventId(e.getEventId())
                .payload(e.getPayload())
                .status(e.getStatus())
                .statusDesc(statusDesc(e.getStatus()))
                .retryCount(e.getRetryCount())
                .nextRetryTime(e.getNextRetryTime())
                .lastError(e.getLastError())
                .sentTime(e.getSentTime())
                .createBy(e.getCreateBy())
                .createTime(e.getCreateTime())
                .updateTime(e.getUpdateTime())
                .build();
    }

    /** 状态码转中文描述（运维展示用） */
    private String statusDesc(Integer status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case OutboxEvent.STATUS_PENDING -> "待发送";
            case OutboxEvent.STATUS_SENDING -> "发送中";
            case OutboxEvent.STATUS_SENT -> "已发送";
            case OutboxEvent.STATUS_FAILED -> "失败终态";
            default -> "未知";
        };
    }

    /** 失败原因截断到字段长度上限（UTF-16 长度，超长直接截尾） */
    private String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
