package com.example.aeron.spring.gateway.service;

import com.example.aeron.spring.autoconfigure.client.TradingClient;
import com.example.aeron.spring.autoconfigure.client.TradingClient.Reply;
import com.example.aeron.spring.common.constants.LogConst;
import com.example.aeron.spring.protocol.model.Order;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutionException;

@Service
@RequiredArgsConstructor
@Slf4j(topic = LogConst.DATA_LOG)
public final class OrderService {
    private final TradingClient client;

    public Reply place(Order order) throws ExecutionException, InterruptedException {
        Reply reply = client.place(order).get();
        logOrder("place", reply);
        return reply;
    }

    public Reply cancel(long orderId, long memberId) throws ExecutionException, InterruptedException {
        Reply reply = client.cancel(orderId, memberId).get();
        logOrder("cancel", reply);
        return reply;
    }

    private void logOrder(String action, Reply reply) {
        log.info("{}|-|{}|{}|{}|{}", action, reply.correlationId(), reply.orderId(), reply.result(), reply.position());
    }
}
