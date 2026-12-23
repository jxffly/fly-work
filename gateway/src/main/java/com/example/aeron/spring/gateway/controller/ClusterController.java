package com.example.aeron.spring.gateway.controller;

import com.example.aeron.spring.gateway.model.SnapshotIntervalRequest;
import com.example.aeron.spring.autoconfigure.framework.TokenVerify;
import com.example.aeron.spring.autoconfigure.client.TradingClient;
import com.example.aeron.spring.autoconfigure.client.TradingClient.Reply;
import com.example.aeron.spring.common.base.ServerRsp;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.concurrent.ExecutionException;

import static com.example.aeron.spring.autoconfigure.framework.TokenType.ADMIN;

/**
 * 集群管理
 * 查询集群状态及控制快照，使用管理令牌。
 *
 * @module gateway
 * @author Codex
 * @date 2026/12/18
 */
@RestController
@RequestMapping("/cluster")
@TokenVerify(ADMIN)
public final class ClusterController {
    private final TradingClient client;

    public ClusterController(TradingClient client) {
        this.client = client;
    }

    /**
     * 查询集群状态
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。无请求体。查询经过共识日志，避免频繁轮询。
     *
     * @return {@link ServerRsp} 包含 {@link Reply}， 当前 Leader、订单总数、日志位置和自动快照检查间隔
     */
    @GetMapping("/status")
    public ServerRsp<Reply> status() throws ExecutionException, InterruptedException {
        return ReplyMapper.toResponse(client.status().get());
    }

    /**
     * 手动触发快照
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。无请求体。通过各节点的 GET /member/snapshots 确认落盘位置。
     *
     * @return {@link ServerRsp} 包含 {@link Reply}， ACCEPTED 表示已接受触发请求，BUSY 表示控制操作忙
     */
    @PostMapping("/snapshot")
    public ServerRsp<Reply> snapshot() throws ExecutionException, InterruptedException {
        return ReplyMapper.toResponse(client.snapshot().get());
    }

    /**
     * 设置自动快照间隔
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。使用 application/json，订单状态未变化时跳过快照。
     * <pre>{"intervalSeconds":30}</pre>
     *
     * @param body {@link SnapshotIntervalRequest} JSON 配置对象，必须传 intervalSeconds，整数秒，范围 0 到 86400，0 停用
     * @return {@link ServerRsp} 包含 {@link Reply}， 集群提交配置后的回执，intervalSeconds 为生效的间隔秒数
     */
    @PutMapping("/snapshot/auto")
    public ServerRsp<Reply> configure(@Valid @RequestBody SnapshotIntervalRequest body)
            throws ExecutionException, InterruptedException {
        return ReplyMapper.toResponse(client.configure(body.intervalSeconds()).get());
    }

}
