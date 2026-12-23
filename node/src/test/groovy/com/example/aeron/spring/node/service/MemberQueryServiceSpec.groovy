package com.example.aeron.spring.node.service

import spock.lang.Specification
import spock.lang.TempDir
import com.example.aeron.spring.autoconfigure.config.NodeSettings
import com.example.aeron.spring.autoconfigure.config.Topology
import com.example.aeron.spring.autoconfigure.node.MemberRuntime
import com.example.aeron.spring.common.base.BizException
import io.aeron.cluster.ConsensusModule
import io.aeron.cluster.ElectionState
import io.aeron.cluster.service.Cluster
import org.agrona.concurrent.UnsafeBuffer
import org.agrona.concurrent.status.CountersManager
import static io.aeron.AeronCounters.*
import static org.agrona.concurrent.status.CountersReader.*

import java.nio.file.Files
import java.nio.file.Path

class MemberQueryServiceSpec extends Specification {
    @TempDir
    Path directory

    private MemberQueryService queries
    private final counters = new CountersManager(new UnsafeBuffer(new byte[16 * METADATA_LENGTH]),
            new UnsafeBuffer(new byte[16 * COUNTER_LENGTH]))

    def setup() {
        def settings = new NodeSettings(2, directory, 2, '16m')
        def service = new OrderService()
        def runtime = new MemberRuntime(new Topology(null, 31000), settings, service)
        queries = new MemberQueryService(settings, service, runtime)
    }

    private int add(int type, long value, int clusterId = 7) {
        int id = counters.allocate('test', type, { key -> key.putInt(0, clusterId) })
        counters.setCounterValue(id, value)
        id
    }

    def "未启动时拒绝返回虚假的 FOLLOWER 且不会创建数据目录"() {
        when:
        queries.status()

        then:
        thrown(BizException)
        queries.recordings().isEmpty()
        queries.snapshots().isEmpty()
        !Files.exists(directory.resolve('member-2'))
    }

    def "只读指定集群的计数器，缺失时拒绝采样，重新分配后读取新值"() {
        given:
        add(CLUSTER_NODE_ROLE_TYPE_ID, Cluster.Role.FOLLOWER.code(), 1)
        add(CLUSTER_NODE_ROLE_TYPE_ID, Cluster.Role.LEADER.code())
        add(CLUSTER_CONSENSUS_MODULE_STATE_TYPE_ID, ConsensusModule.State.ACTIVE.code())
        add(CLUSTER_ELECTION_STATE_TYPE_ID, ElectionState.CLOSED.code())
        add(CLUSTER_LEADERSHIP_TERM_ID_TYPE_ID, 3)
        add(CLUSTER_COMMIT_POSITION_TYPE_ID, 1234)
        add(CLUSTER_ELECTION_COUNT_TYPE_ID, 2)
        int old = add(CLUSTER_SNAPSHOT_COUNTER_TYPE_ID, 9)
        def status = queries.sample(counters, 7)

        expect:
        status.id() == 2
        status.role() == Cluster.Role.LEADER
        status.consensusState() == ConsensusModule.State.ACTIVE
        status.electionState() == ElectionState.CLOSED
        status.leadershipTermId() == 3
        status.commitPosition() == 1234
        status.snapshotCount() == 9
        status.electionCount() == 2
        status.appendPosition() == -1
        status.lastCommandPosition() == -1

        when:
        counters.free(old)
        add(CLUSTER_SNAPSHOT_COUNTER_TYPE_ID, 42, 1)
        queries.sample(counters, 7)

        then:
        thrown(BizException)

        when:
        add(CLUSTER_SNAPSHOT_COUNTER_TYPE_ID, 0)

        then:
        queries.sample(counters, 7).snapshotCount() == 0
    }
}
