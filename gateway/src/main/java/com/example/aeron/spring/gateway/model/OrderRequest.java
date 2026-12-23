package com.example.aeron.spring.gateway.model;

import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.wire.*;
import jakarta.validation.constraints.*;

/**
 * 下单请求
 * 所有字段必填。重试时保留原始时间戳和所有其他字段。
 * @module gateway
 * @author Codex
 * @date 2026/12/18
 *
 * @param orderId 全局唯一的正整数订单号，例如 10001
 * @param memberId 会员 ID，正整数，例如 9
 * @param symbolId 交易标的 ID，正整数，例如 7
 * @param price 整数价格。限价单必须大于 0，市价单必须等于 0
 * @param quantity 订单数量，正整数，例如 10
 * @param timestamp Unix 毫秒时间戳，正整数，例如 1780000000000
 * @param side 买卖方向，BUY 买入，SELL 卖出，参见 {@link Side}
 * @param orderType 订单类型，LIMIT 限价，MARKET 市价，参见 {@link OrderType}
 * @param timeInForce 有效期类型，GTC、IOC 或 FOK，参见 {@link TimeInForce}
 */
@ValidOrderPrice
public record OrderRequest(
    @NotNull(message = "必填") @Positive Long orderId,
    @NotNull(message = "必填") @Positive Long memberId,
    @NotNull(message = "必填") @Positive Long symbolId,
    @NotNull(message = "必填") Long price,
    @NotNull(message = "必填") @Positive Long quantity,
    @NotNull(message = "必填") @Positive Long timestamp,
    @NotNull(message = "必填") @Pattern(regexp = "BUY|SELL") String side,
    @NotNull(message = "必填") @Pattern(regexp = "LIMIT|MARKET") String orderType,
    @NotNull(message = "必填") @Pattern(regexp = "GTC|IOC|FOK") String timeInForce
) {
    public Order toOrder() {
        return new Order(orderId, memberId, symbolId, price, quantity, timestamp,
            Side.valueOf(side), OrderType.valueOf(orderType), TimeInForce.valueOf(timeInForce));
    }
}
