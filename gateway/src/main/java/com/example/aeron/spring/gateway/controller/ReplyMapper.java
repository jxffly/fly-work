package com.example.aeron.spring.gateway.controller;

import com.example.aeron.spring.autoconfigure.client.TradingClient.Reply;
import com.example.aeron.spring.common.base.BaseErrorCode;
import com.example.aeron.spring.common.base.ServerRsp;
import com.example.aeron.spring.gateway.model.OrderErrorCode;

/** 将集群回执转换为网关响应，保留失败回执中的订单及日志位置信息。 */
final class ReplyMapper {
    private ReplyMapper() {}

    static ServerRsp<Reply> toResponse(Reply ack) {
        return switch (ack.result()) {
            case CREATED, ACCEPTED, DUPLICATE, OK, CANCELLED, ALREADY_CANCELLED -> ServerRsp.success(ack);
            case NOT_FOUND -> ServerRsp.of(OrderErrorCode.ORDER_NOT_FOUND, ack);
            case BUSY -> ServerRsp.of(BaseErrorCode.SNAPSHOT_BUSY, ack);
            case CONFLICT -> ServerRsp.of(OrderErrorCode.ORDER_CONFLICT, ack);
            case INVALID, NULL_VAL -> ServerRsp.of(BaseErrorCode.VALIDATION_FAILED, ack);
        };
    }
}
