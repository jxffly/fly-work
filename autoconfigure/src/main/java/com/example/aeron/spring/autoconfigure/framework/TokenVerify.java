package com.example.aeron.spring.autoconfigure.framework;

import java.lang.annotation.*;

/** 校验 Bearer 令牌。方法配置覆盖类配置，默认要求管理令牌。 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface TokenVerify {
    TokenType value() default TokenType.ADMIN;
}
