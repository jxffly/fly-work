package com.example.aeron.spring.node.model;

import io.aeron.cluster.ConsensusModule;
import io.aeron.cluster.ElectionState;
import io.aeron.cluster.service.Cluster;

/**
 * 节点状态。
 * @module node
 * @author Codex
 * @date 2026/12/18
 * @param id 成员编号，起始值为 0
 * @param role 本地集群角色，参见 {@link Cluster.Role}
 * @param consensusState 本机共识模块状态
 * @param electionState 本机选举状态，CLOSED 表示当前没有选举
 * @param leadershipTermId 本机已知的领导任期
 * @param commitPosition 集群日志提交位置，单位字节
 * @param appendPosition 本地 Archive 的集群日志录制位置，暂不可用时为 -1
 * @param lastCommandPosition 最近一条已处理的业务指令位置，尚未处理指令时为 -1
 * @param snapshotCount 本次进程运行期间完成的快照数
 * @param electionCount 本次进程运行期间的选举计数
 */
public record MemberStatus(
    int id,
    Cluster.Role role,
    ConsensusModule.State consensusState,
    ElectionState electionState,
    long leadershipTermId,
    long commitPosition,
    long appendPosition,
    long lastCommandPosition,
    long snapshotCount,
    long electionCount
) {}
