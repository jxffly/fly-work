package com.example.aeron.spring.autoconfigure.framework;

import com.example.aeron.spring.common.base.*;
import com.example.aeron.spring.common.constants.LogConst;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.HttpRequestMethodNotSupportedException;

/** 网关和节点共用的异常处理。具体接口的校验异常由优先级更高的处理器接收。 */
@Slf4j(topic = LogConst.SERVER_LOG)
@RestControllerAdvice
public class ApiExceptionAdvice {
    @ExceptionHandler(BizException.class)
    public ServerRsp<Void> handleBizException(BizException e) {
        return ServerRsp.from(e);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ServerRsp<Void> invalidMethod() {
        return ServerRsp.fail(BaseErrorCode.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler(Exception.class)
    public ServerRsp<Void> unexpected(Exception e) {
        log.error("Unhandled API exception", e);
        return ServerRsp.fail(BaseErrorCode.INTERNAL_ERROR);
    }
}
