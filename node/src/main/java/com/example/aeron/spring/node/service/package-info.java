/**
 * 负责订单状态机、账本及快照恢复。状态变更由集群线程串行执行，管理查询只读取成员角色和本机录制元数据。
 */
package com.example.aeron.spring.node.service;
