package com.example.aeron.spring.autoconfigure.framework;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.security.MessageDigest;

import static com.example.aeron.spring.common.base.BaseErrorCode.UNAUTHORIZED;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class TokenVerifyInterceptor implements HandlerInterceptor {
    private final byte[] admin;
    private final byte[] order;

    public TokenVerifyInterceptor(String adminToken, String orderToken) {
        admin = ("Bearer " + adminToken).getBytes(UTF_8);
        order = orderToken == null ? null : ("Bearer " + orderToken).getBytes(UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        byte[] expected = switch (tokenType(handler)) {
            case ADMIN -> admin;
            case ORDER -> order;
        };
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (expected == null || authorization == null ||
                !MessageDigest.isEqual(expected, authorization.getBytes(UTF_8))) {
            throw UNAUTHORIZED.exception();
        }
        return true;
    }

    private static TokenType tokenType(Object handler) {
        if (handler instanceof HandlerMethod method) {
            TokenVerify verify = method.getMethodAnnotation(TokenVerify.class);
            if (verify == null) verify = method.getBeanType().getAnnotation(TokenVerify.class);
            if (verify != null) return verify.value();
        }
        // 未标注的入口仍需管理令牌。
        return TokenType.ADMIN;
    }
}
