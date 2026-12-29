package cn.greensmartplanet.gsc.trade.controller;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.framework.audit.AuditLog;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.vo.OutboxEventVO;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Outbox 消息事件运维 Controller — 失败事件查询、状态统计与人工重放
 * <p>
 * 仅平台超管可访问（{@code *:*:*} 通配权限）：事件跨租户、含业务载荷，属平台级运维能力。
 * 重放为写操作，记 @AuditLog 审计。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/api/admin/procurement/outbox")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('*:*:*')")
@Tag(name = "Outbox 消息运维")
public class OutboxController {

    private final OutboxEventService outboxEventService;

    @Operation(summary = "分页查询 Outbox 事件（可按状态/事件类型/业务键过滤）")
    @GetMapping
    public R<PageResult<OutboxEventVO>> page(
            @Parameter(description = "页码") @RequestParam(defaultValue = "1") int pageNum,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") int pageSize,
            @Parameter(description = "状态：0待发送 1发送中 2已发送 3失败终态") @RequestParam(required = false) Integer status,
            @Parameter(description = "事件类型，如 CONTRACT_SIGNED") @RequestParam(required = false) String eventType,
            @Parameter(description = "业务键，如 contract:{合同ID}") @RequestParam(required = false) String bizKey) {
        return R.ok(outboxEventService.page(pageNum, pageSize, status, eventType, bizKey));
    }

    @Operation(summary = "Outbox 事件状态统计（含待发送最老事件年龄）")
    @GetMapping("/stats")
    public R<OutboxStatsVO> stats() {
        return R.ok(outboxEventService.stats());
    }

    @Operation(summary = "人工重放失败终态事件（重置为待发送并清空重试计数）")
    @AuditLog(module = "消息补偿", operation = "UPDATE", desc = "重放 Outbox 失败事件", targetType = "OutboxEvent")
    @PostMapping("/{id}/replay")
    public R<Void> replay(@PathVariable Long id) {
        outboxEventService.replay(id);
        return R.ok();
    }
}
