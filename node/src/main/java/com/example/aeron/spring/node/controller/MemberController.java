package com.example.aeron.spring.node.controller;

import com.example.aeron.spring.autoconfigure.framework.TokenVerify;
import com.example.aeron.spring.node.service.MemberQueryService;
import com.example.aeron.spring.node.model.MemberStatus;
import com.example.aeron.spring.node.model.RecordingEntry;
import com.example.aeron.spring.node.model.SnapshotInfo;
import com.example.aeron.spring.common.base.ServerRsp;
import org.springframework.web.bind.annotation.*;
import java.util.List;

import static com.example.aeron.spring.autoconfigure.framework.TokenType.ADMIN;

/**
 * 订单引擎节点管理
 * 查询本机成员角色、Archive 录制和已完成快照。所有接口使用管理令牌。
 *
 * @module node
 * @author Codex
 * @date 2026/12/18
 */
@RestController
@RequestMapping("/member")
@TokenVerify(ADMIN)
public final class MemberController {
    private final MemberQueryService queries;

    MemberController(MemberQueryService queries) {
        this.queries = queries;
    }

    /**
     * 查询本机角色、选举状态、日志进度和快照计数
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。无请求体。
     * @return {@link ServerRsp} 包含 {@link MemberStatus} 本节点状态。核心计数器不可用时返回服务不可用，单次采样不能证明已追平
     */
    @GetMapping("/status")
    public ServerRsp<MemberStatus> status() {
        return ServerRsp.success(queries.status());
    }

    /**
     * 查询本机录制记录
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。无请求体。
     * @return {@link ServerRsp} 包含 {@link RecordingEntry} 本节点的 RecordingLog 条目，包含已失效的记录
     */
    @GetMapping("/recordings")
    public ServerRsp<List<RecordingEntry>> recordings() {
        return ServerRsp.success(queries.recordings());
    }

    /**
     * 查询本机已完成的快照
     * 请求头 Authorization 为 Bearer ADMIN_TOKEN。无请求体。
     * @return {@link ServerRsp} 包含 {@link SnapshotInfo} 同一任期和日志位置上已配对的有效服务快照与共识快照
     */
    @GetMapping("/snapshots")
    public ServerRsp<List<SnapshotInfo>> snapshots() {
        return ServerRsp.success(queries.snapshots());
    }
}
