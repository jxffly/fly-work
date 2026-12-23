package com.example.aeron.spring.common.base;

import lombok.Getter;

import java.io.Serial;
import java.util.Map;
import java.util.Objects;

/** 业务异常。错误码和消息在创建时确定，原始异常仅用于内部诊断。 */
@Getter
public class BizException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final int code;
    private final String msg;
    /** 仅供本次请求构造响应，扩展值不要求支持 Java 原生序列化。 */
    private final transient Map<String, Object> extendData;

    public BizException(ErrCode errCode) {
        this(errCode, Map.of(), null);
    }

    public BizException(ErrCode errCode, Throwable cause) {
        this(errCode, Map.of(), cause);
    }

    public BizException(ErrCode errCode, Map<String, ?> details) {
        this(errCode, details, null);
    }

    public BizException(ErrCode errCode, Map<String, ?> details, Throwable cause) {
        Objects.requireNonNull(errCode, "errCode");
        super(errCode.getMsg(), cause);
        this.code = errCode.getCode();
        this.msg = errCode.getMsg();
        if (code == BaseErrorCode.SUCCESS.getCode()) {
            throw new IllegalArgumentException("Success code cannot represent a business error");
        }
        this.extendData = Map.copyOf(details);
    }
    public Map<String, Object> getExtendData() {
        // 原生反序列化会跳过 transient 字段，响应转换时仍需返回非空集合。
        return extendData == null ? Map.of() : extendData;
    }
}
