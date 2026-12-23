package com.example.aeron.spring.gateway.framework;

import com.example.aeron.spring.common.base.*;
import com.example.aeron.spring.common.constants.LogConst;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.http.converter.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import tools.jackson.databind.DatabindException;
import java.io.*;
import java.lang.reflect.Type;
import java.util.*;
import java.util.concurrent.*;

@Slf4j(topic = LogConst.SERVER_LOG)
@Order(0)
@RestControllerAdvice
final class GatewayAdvice extends RequestBodyAdviceAdapter {
    private static final int MAX_BODY_BYTES = 4096;

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter, Type type,
                                          Class<? extends HttpMessageConverter<?>> converter) throws IOException {
        // Count actual bytes even when a chunked request has no Content-Length.
        byte[] bytes = input.getBody().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) throw BaseErrorCode.CONTENT_TOO_LARGE.exception(Map.of("maxBytes", MAX_BODY_BYTES));
        return new HttpInputMessage() {
            public InputStream getBody() { return new ByteArrayInputStream(bytes); }
            public HttpHeaders getHeaders() { return input.getHeaders(); }
        };
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ServerRsp<Void> unsupportedMediaType() {
        return ServerRsp.fail(BaseErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ServerRsp<Map<String, String>> validation(MethodArgumentNotValidException e) {
        Map<String, String> fields = new TreeMap<>();
        e.getBindingResult().getFieldErrors().forEach(f ->
            fields.putIfAbsent(f.getField(), Objects.toString(f.getDefaultMessage(), "参数无效")));
        return ServerRsp.of(BaseErrorCode.VALIDATION_FAILED, fields);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ServerRsp<Map<String, String>> invalidJson(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof DatabindException mapping && !mapping.getPath().isEmpty()) {
            String field = mapping.getPath().getFirst().getPropertyName();
            if (field != null) return ServerRsp.of(BaseErrorCode.INVALID_JSON, Map.of(field, "字段名或类型不正确"));
        }
        return ServerRsp.of(BaseErrorCode.INVALID_JSON, Map.of());
    }

    @ExceptionHandler(RejectedExecutionException.class)
    ServerRsp<Void> overloaded(HttpServletResponse response) {
        response.setHeader(HttpHeaders.RETRY_AFTER, "1");
        return ServerRsp.fail(BaseErrorCode.QUEUE_FULL);
    }

    @ExceptionHandler({ExecutionException.class, InterruptedException.class, IllegalStateException.class})
    ServerRsp<Void> unavailable(Exception e, HttpServletRequest request) {
        Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof BizException business) return ServerRsp.from(business);
        log.error("Gateway request failed method={} path={} code={}",
                request.getMethod(), request.getRequestURI(), BaseErrorCode.SERVICE_UNAVAILABLE.getCode(), e);
        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        return ServerRsp.fail(BaseErrorCode.SERVICE_UNAVAILABLE);
    }
}
