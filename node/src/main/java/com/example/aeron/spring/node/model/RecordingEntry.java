package com.example.aeron.spring.node.model;

import io.aeron.cluster.RecordingLog;

/**
 * 录制日志条目。
 * @module node
 * @author Codex
 * @date 2026/12/18
 * @param term Leader 任期
 * @param position 集群日志位置
 * @param recordingId 录制编号
 * @param serviceId 服务编号，-1 表示共识模块快照
 * @param type Aeron RecordingLog 条目类型，参见 {@link RecordingLog}
 * @param valid 条目是否有效
 */
public record RecordingEntry(
    long term,
    long position,
    long recordingId,
    int serviceId,
    int type,
    boolean valid
) {}
