package com.example.aeron.spring.gateway.model;

import com.example.aeron.spring.common.base.ErrCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 订单号段 20000 至 29999。 */
@Getter
@RequiredArgsConstructor
public enum OrderErrorCode implements ErrCode {
    ORDER_NOT_FOUND(20001, "订单不存在或会员不匹配"),
    ORDER_CONFLICT(20002, "订单号已存在且订单内容不同");

    private final int code;
    private final String msg;
}
