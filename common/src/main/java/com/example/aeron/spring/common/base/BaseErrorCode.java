package com.example.aeron.spring.common.base;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 系统保留 0 到 9999，另有跨模块共用的固定错误码。 */
@Getter
@RequiredArgsConstructor
public enum BaseErrorCode implements ErrCode {
    SUCCESS(0, "成功"),
    SYSTEM_FAILURE(99999, "系统故障"),
    SIGNATURE_INVALID(99998, "验签错误"),
    INVALID_JSON(99997, "请检查 JSON 格式、字段名称和类型，字段不能重复"),
    CONTENT_TOO_LARGE(99996, "请求体超过大小限制"),
    UNSUPPORTED_MEDIA_TYPE(99995, "请使用 application/json"),
    QUEUE_FULL(99994, "请求队列已满，请稍后重试"),
    SERVICE_UNAVAILABLE(99993, "服务不可用或提交结果未知，请使用相同参数重试"),
    SNAPSHOT_BUSY(99992, "集群控制操作忙，请稍后重试"),
    METHOD_NOT_ALLOWED(99991, "请求格式非法"),
    UNAUTHORIZED(100001, "未登录"),
    VALIDATION_FAILED(100400, "参数错误"),
    INTERNAL_ERROR(100500, "系统错误");

    private final int code;
    private final String msg;
}
