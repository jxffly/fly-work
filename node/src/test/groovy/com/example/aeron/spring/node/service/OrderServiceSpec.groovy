package com.example.aeron.spring.node.service

import com.example.aeron.spring.protocol.utils.Frames
import com.example.aeron.spring.wire.*
import io.aeron.cluster.service.ClientSession
import io.aeron.cluster.service.Cluster
import org.agrona.concurrent.UnsafeBuffer
import spock.lang.Specification

class OrderServiceSpec extends Specification {
    private final OrderService service = new OrderService()
    private Cluster.Role role = Cluster.Role.LEADER
    private final List receipts = []
    private final ClientSession session = Stub(ClientSession) {
        offer(_, _, _) >> { buffer, offset, length ->
            Frames.check(buffer, offset, length, OrderReportDecoder.TEMPLATE_ID)
            def report = new OrderReportDecoder().wrap(buffer, offset + Frames.HEADER,
                    OrderReportDecoder.BLOCK_LENGTH, OrderReportDecoder.SCHEMA_VERSION)
            receipts << [report.correlationId(), report.orderId(), report.result(), report.count(), report.seconds()]
            1L
        }
    }

    def setup() {
        service.onStart(Stub(Cluster) {
            role() >> { this.role }
        }, null)
    }

    private void send(UnsafeBuffer frame) {
        service.onSessionMessage(session, 100L, frame, 0, frame.capacity(), null)
    }

    private static UnsafeBuffer legacyOrder() {
        def frame = new UnsafeBuffer(new byte[Frames.HEADER + LegacyCommandEncoder.BLOCK_LENGTH])
        new LegacyCommandEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder())
                .correlationId(1).action(Action.PLACE).seconds(0).orderId(77).memberId(2)
                .symbolId(1).price(42).quantity(1).timestamp(1000)
                .side(Side.SELL).orderType(OrderType.LIMIT).timeInForce(TimeInForce.IOC)
        frame
    }

    def "旧版下单与新版撤单共享账本，查询不沿用订单号"() {
        when:
        send(legacyOrder())
        send(Frames.cancelOrder(2, 77, 2))
        send(Frames.queryStatus(3))

        then:
        receipts == [[1, 77, Result.CREATED, 1, 0],
                     [2, 77, Result.CANCELLED, 1, 0],
                     [3, 0, Result.OK, 1, 0]]
    }

    def "坏帧不沿用上次关联编号，非法指令不修改状态"() {
        when:
        send(Frames.snapshotConfig(4, 0))
        send(new UnsafeBuffer(new byte[1]))
        send(Frames.snapshotConfig(5, -1))
        send(Frames.cancelOrder(6, 77, 0))
        send(Frames.queryStatus(7))

        then:
        receipts == [[4, 0, Result.OK, 0, 0],
                     [0, 0, Result.INVALID, 0, 0],
                     [5, 0, Result.INVALID, 0, 0],
                     [6, 0, Result.INVALID, 0, 0],
                     [7, 0, Result.OK, 0, 0]]
    }

    def "Follower 应用指令且不发送回执，成为 Leader 后可识别重试"() {
        when:
        role = Cluster.Role.FOLLOWER
        send(legacyOrder())
        role = Cluster.Role.LEADER
        send(legacyOrder())

        then:
        receipts == [[1, 77, Result.DUPLICATE, 1, 0]]
    }
}
