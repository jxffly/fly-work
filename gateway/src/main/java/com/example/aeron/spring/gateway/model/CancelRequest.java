package com.example.aeron.spring.gateway.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 撤单请求
 * 按会员 ID 核对原订单归属。
 * @module gateway
 * @author Codex
 * @date 2026/12/18
 *
 * @param orderId 原始订单号，必填正整数，例如 10001
 * @param memberId 原单会员 ID，必填正整数，例如 9
 */
public record CancelRequest(
    @NotNull(message = "必填") @Positive Long orderId,
    @NotNull(message = "必填") @Positive Long memberId) {}
