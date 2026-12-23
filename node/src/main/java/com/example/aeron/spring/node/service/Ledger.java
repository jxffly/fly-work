package com.example.aeron.spring.node.service;

import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.wire.Result;
import java.util.*;

final class Ledger {
    private final Map<Long, Order> orders = new LinkedHashMap<>();

    // 撤单后保留原单，重试时仍能区分重复下单和同一订单号下的参数冲突。
    private final Set<Long> cancelled = new HashSet<>();

    Result cancel(long orderId, long memberId) {
        Order order = orders.get(orderId);
        if (order == null || order.memberId() != memberId) return Result.NOT_FOUND;
        return cancelled.add(orderId) ? Result.CANCELLED : Result.ALREADY_CANCELLED;
    }

    boolean cancelled(long id) { return cancelled.contains(id); }
    // 新增订单和首次撤单各推进一次版本，重复请求不会触发额外快照。
    long revision() { return (long)orders.size() + cancelled.size(); }

    Result place(Order order) {
        Order existing = orders.putIfAbsent(order.orderId(), order);
        if (existing == null) return Result.CREATED;
        if (!existing.equals(order)) return Result.CONFLICT;
        return cancelled(order.orderId()) ? Result.ALREADY_CANCELLED : Result.DUPLICATE;
    }

    int size() { return orders.size(); }
    Collection<Order> entries() { return Collections.unmodifiableCollection(orders.values()); }
}
