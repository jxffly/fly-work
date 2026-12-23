package com.example.aeron.spring.node.service;

import com.example.aeron.spring.autoconfigure.config.NodeSettings;
import com.example.aeron.spring.autoconfigure.node.MemberRuntime;
import com.example.aeron.spring.common.base.BaseErrorCode;
import com.example.aeron.spring.node.model.MemberStatus;
import com.example.aeron.spring.node.model.RecordingEntry;
import com.example.aeron.spring.node.model.SnapshotInfo;
import io.aeron.Aeron;
import io.aeron.archive.status.RecordingPos;
import io.aeron.cluster.ConsensusModule;
import io.aeron.cluster.ElectionState;
import io.aeron.cluster.RecordingLog;
import io.aeron.cluster.service.Cluster;
import io.aeron.cluster.service.ClusterCounters;
import org.agrona.concurrent.status.CountersReader;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.util.*;

import static io.aeron.AeronCounters.*;

/** 只读查询本地成员及录制元数据，不通过共识日志提交指令。 */
@Service
public final class MemberQueryService {
    private final NodeSettings settings;
    private final OrderService service;

    private final MemberRuntime runtime;
    private long recordingId = RecordingPos.NULL_RECORDING_ID;

    MemberQueryService(NodeSettings settings, OrderService service, MemberRuntime runtime) {
        this.settings = settings;
        this.service = service;
        this.runtime = runtime;
    }

    public synchronized MemberStatus status() {
        return runtime.readCounters(this::sample);
    }

    MemberStatus sample(CountersReader reader, int clusterId) {
        var counters = new Counters(reader, clusterId);
        long term = counters.read(CLUSTER_LEADERSHIP_TERM_ID_TYPE_ID);
        var status = new MemberStatus(settings.id(),
            Cluster.Role.get(counters.read(CLUSTER_NODE_ROLE_TYPE_ID)),
            ConsensusModule.State.get(counters.read(CLUSTER_CONSENSUS_MODULE_STATE_TYPE_ID)),
            ElectionState.get(counters.read(CLUSTER_ELECTION_STATE_TYPE_ID)),
            term, counters.read(CLUSTER_COMMIT_POSITION_TYPE_ID), appendPosition(reader),
            service.lastCommandPosition(), counters.read(CLUSTER_SNAPSHOT_COUNTER_TYPE_ID),
            counters.read(CLUSTER_ELECTION_COUNT_TYPE_ID));
        if (term != counters.read(CLUSTER_LEADERSHIP_TERM_ID_TYPE_ID)) {
            throw BaseErrorCode.SERVICE_UNAVAILABLE.exception();
        }
        return status;
    }

    // 同一节点有日志和快照等多条录制。只缓存任期日志的 recordingId，不保存可复用的 counterId。
    private long appendPosition(CountersReader reader) {
        int id = findRecording(reader);
        if (id == CountersReader.NULL_COUNTER_ID) {
            var dir = settings.home().resolve("cluster");
            if (!Files.isRegularFile(dir.resolve("recording.log"))) return Aeron.NULL_VALUE;
            try (var log = new RecordingLog(dir.toFile(), false)) {
                recordingId = log.findLastTermRecordingId();
            }
            id = findRecording(reader);
        }
        if (id == CountersReader.NULL_COUNTER_ID) return Aeron.NULL_VALUE;
        long position = reader.getCounterValue(id);
        return RecordingPos.isActive(reader, id, recordingId) ? position : Aeron.NULL_VALUE;
    }

    private int findRecording(CountersReader reader) {
        if (recordingId == RecordingPos.NULL_RECORDING_ID) return CountersReader.NULL_COUNTER_ID;
        // 每个成员独占本地 MediaDriver 和 Archive。
        return RecordingPos.findCounterIdByRecording(reader, recordingId, Aeron.NULL_VALUE);
    }

    private record Counters(CountersReader reader, int clusterId) {
        long read(int type) {
            int id = ClusterCounters.find(reader, type, clusterId);
            if (id == CountersReader.NULL_COUNTER_ID) throw BaseErrorCode.SERVICE_UNAVAILABLE.exception();
            long registration = reader.getCounterRegistrationId(id);
            long value = reader.getCounterValue(id);
            if (reader.getCounterState(id) != CountersReader.RECORD_ALLOCATED ||
                reader.getCounterTypeId(id) != type || registration != reader.getCounterRegistrationId(id)) {
                throw BaseErrorCode.SERVICE_UNAVAILABLE.exception();
            }
            return value;
        }
    }

    public synchronized List<RecordingEntry> recordings() {
        var dir = settings.home().resolve("cluster");
        if (!Files.isRegularFile(dir.resolve("recording.log"))) return List.of();
        try (var log = new RecordingLog(dir.toFile(), false)) {
            return log.entries().stream().map(e ->
                new RecordingEntry(e.leadershipTermId, e.logPosition, e.recordingId, e.serviceId, e.type, e.isValid)).toList();
        }
    }

    public synchronized List<SnapshotInfo> snapshots() {
        var dir = settings.home().resolve("cluster");
        if (!Files.isRegularFile(dir.resolve("recording.log"))) return List.of();
        try (var log = new RecordingLog(dir.toFile(), false)) {
            var completed = new ArrayList<SnapshotInfo>();
            var serviceIds = new HashMap<List<Long>, Long>();
            for (var e : log.entries()) {
                if (!e.isValid || e.type != RecordingLog.ENTRY_TYPE_SNAPSHOT) continue;
                var key = List.of(e.leadershipTermId, e.logPosition);
                if (e.serviceId == 0) serviceIds.put(key, e.recordingId);
                if (e.serviceId == -1 && serviceIds.containsKey(key))
                    completed.add(new SnapshotInfo(e.leadershipTermId, e.logPosition, serviceIds.get(key), e.recordingId));
            }
            return completed;
        }
    }
}
