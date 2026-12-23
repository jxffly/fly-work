package com.example.aeron.spring.gateway.model;

import com.example.aeron.spring.common.constants.SnapshotInterval;
import jakarta.validation.constraints.*;

/**
 * 自动快照策略
 * 配置集群定时检查间隔，订单状态无变化时跳过快照。
 * @module gateway
 * @author Codex
 * @date 2026/12/18
 *
 * @param intervalSeconds 必填整数，单位为秒，取值 0 到 86400。0 停用，30 表示每 30 秒检查一次
 */
public record SnapshotIntervalRequest(

    @NotNull(message = "必填，请传入整数秒，示例 30")
    @Min(value = SnapshotInterval.DISABLED, message = "不能小于 0")
    @Max(value = SnapshotInterval.MAX_SECONDS, message = "不能超过 86400 秒")
    Integer intervalSeconds
) {}
