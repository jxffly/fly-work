package com.example.aeron.spring.node.model;

/**
 * 本机完整快照。
 * @module node
 * @author Codex
 * @date 2026/12/18
 * @param term Leader 任期
 * @param position 快照对应的日志位置
 * @param serviceRecording 业务服务快照录制编号
 * @param consensusRecording 共识模块快照录制编号
 */
public record SnapshotInfo(
    long term,
    long position,
    long serviceRecording,
    long consensusRecording
) {}
