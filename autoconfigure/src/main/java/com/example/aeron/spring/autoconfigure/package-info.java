/**
 * 自动装配与运行时适配层。
 * <p>读取 Spring Boot 配置，按角色管理 Aeron 客户端和集群节点生命周期，提供 HTTP 令牌校验。依赖 common 和 protocol，具体业务状态机由节点注入。</p>
 */
@NullMarked
package com.example.aeron.spring.autoconfigure;

import org.jspecify.annotations.NullMarked;
