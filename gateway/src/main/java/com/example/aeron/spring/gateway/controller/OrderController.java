package com.example.aeron.spring.gateway.controller;

import com.example.aeron.spring.autoconfigure.client.TradingClient.Reply;
import com.example.aeron.spring.autoconfigure.framework.TokenVerify;
import com.example.aeron.spring.common.base.ServerRsp;
import com.example.aeron.spring.gateway.model.CancelRequest;
import com.example.aeron.spring.gateway.model.OrderRequest;
import com.example.aeron.spring.gateway.service.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.concurrent.ExecutionException;

import static com.example.aeron.spring.autoconfigure.framework.TokenType.ORDER;

/**
 * 订单交易
 * 提交和撤销订单，使用订单令牌。
 *
 * @module gateway
 * @author Codex
 * @date 2026/12/18
 */
@RestController
@RequestMapping("/orders")
@TokenVerify(ORDER)
@RequiredArgsConstructor
public final class OrderController {
    private final OrderService orderService;

    /**
     * 提交订单
     * 请求头 Authorization 为 Bearer ORDER_TOKEN。所有字段必填。相同订单号重试时必须保持全部字段一致。
     * <pre>{"orderId":10001,"memberId":9,"symbolId":7,"price":1200,"quantity":10,"timestamp":1780000000000,"side":"BUY","orderType":"LIMIT","timeInForce":"GTC"}</pre>
     *
     * @param body {@link OrderRequest} JSON 订单对象，最多 4096 字节
     * @return {@link ServerRsp} 包含 {@link Reply}， CREATED 新增，DUPLICATE 重复，CONFLICT 同号不同内容，ALREADY_CANCELLED 已撤销
     */
    @PostMapping
    public ServerRsp<Reply> place(@Valid @RequestBody OrderRequest body)
            throws ExecutionException, InterruptedException {
        return ReplyMapper.toResponse(orderService.place(body.toOrder()));
    }

    /**
     * 撤销订单
     * 请求头 Authorization 为 Bearer ORDER_TOKEN。撤销后订单号不能复用。
     * <pre>{"orderId":10001,"memberId":9}</pre>
     *
     * @param body {@link CancelRequest} JSON 撤单对象，订单号和会员 ID 均须与原单一致
     * @return {@link ServerRsp} 包含 {@link Reply}， CANCELLED 已撤销，ALREADY_CANCELLED 重复撤销，NOT_FOUND 订单不存在或会员不匹配
     */
    @PostMapping("/cancel")
    public ServerRsp<Reply> cancel(@Valid @RequestBody CancelRequest body)
            throws ExecutionException, InterruptedException {
        return ReplyMapper.toResponse(orderService.cancel(body.orderId(), body.memberId()));
    }
}
