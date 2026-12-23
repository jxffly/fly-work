/**
 * HTTP 网关层。
 * <p>校验请求、提交集群指令并将回执或异常转换为 HTTP 响应。通过客户端访问集群，不读取节点磁盘。订单接口错误码在此实现公共 ErrCode 接口。</p>
 */
package com.example.aeron.spring.gateway;
