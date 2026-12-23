/**
 * 对外提供下单、撤单和集群控制接口。订单请求交给 OrderService，集群管理请求交给 TradingClient，回执统一转换为 HTTP 响应。
 */
package com.example.aeron.spring.gateway.controller;
