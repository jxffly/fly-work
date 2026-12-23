package com.example.aeron.spring.common.base;

import lombok.Data;

import java.util.HashMap;
import java.util.Map;

/**
 * 统一服务响应
 * 业务码与传输协议无关，调用方按 code 判断结果。
 * @module common
 * @param <T> 集群回执或校验错误明细
 */
@Data
public class ServerRsp<T> {

    /** 整数业务码，0 表示成功 */
    private int code;
    /** 结果说明 */
    private String msg;
    /** 集群回执、字段校验错误或空值 */
    private T data;
    /** 可公开的扩展信息，键和值均为字符串，无扩展信息时为空对象。 */
    private Map<String, Object> extendData = Map.of();

    public static <T> ServerRsp<T> success(T data) {
        return of(BaseErrorCode.SUCCESS, data);
    }

    public static <T> ServerRsp<T> fail(ErrCode error) {
        return of(error, null);
    }
    public static <T> ServerRsp<T> fail(ErrCode error,Map<String, Object> extendData) {
        return of(error, null, extendData);
    }


    public static <T> ServerRsp<T> of(ErrCode error, T data) {
        return of(error, data, Map.of());
    }

    public static <T> ServerRsp<T> of(ErrCode error, T data, Map<String, Object> extendData) {
        return of(error.getCode(), error.getMsg(), data, extendData);
    }

    /** 同步和异步异常统一使用创建异常时的错误码和消息，保留内部异常链供服务端诊断。 */
    public static ServerRsp<Void> from(BizException error) {
        Map<String, Object> fields = new HashMap<>();
        error.getExtendData().forEach((key, value) -> fields.put(key, value.toString()));
        return of(error.getCode(), error.getMsg(), null, fields);
    }

    private static <T> ServerRsp<T> of(int code, String msg, T data, Map<String, Object> extendData) {
        ServerRsp<T> rsp = new ServerRsp<>();
        rsp.code = code;
        rsp.msg = msg;
        rsp.data = data;
        rsp.extendData = Map.copyOf(extendData);
        return rsp;
    }
}
