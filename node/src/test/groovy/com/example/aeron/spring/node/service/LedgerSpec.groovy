package com.example.aeron.spring.node.service

import spock.lang.Specification
import java.util.zip.CRC32C
import static java.nio.ByteOrder.LITTLE_ENDIAN
import com.example.aeron.spring.protocol.model.Order
import com.example.aeron.spring.protocol.utils.Frames
import com.example.aeron.spring.wire.*
import org.agrona.concurrent.UnsafeBuffer

class LedgerSpec extends Specification {
    private static Order order(long price) {
        new Order(77, 2, 1, price, 100, 1000, Side.SELL, OrderType.LIMIT, TimeInForce.IOC)
    }

    def "重传或同号冲突不改变原订单"() {
        given:
        def ledger = new Ledger()

        expect:
        ledger.place(order(42)) == Result.CREATED
        ledger.place(order(43)) == Result.CONFLICT
        ledger.place(order(42)) == Result.DUPLICATE
        ledger.size() == 1
    }

    def "解码前校验帧长度和协议版本"() {
        given:
        def msg = Frames.newOrder(8, 15, order(42))

        expect:
        Frames.template(msg, 0, msg.capacity()) == NewOrderDecoder.TEMPLATE_ID

        when:
        Frames.template(msg, 0, msg.capacity() - 1)

        then:
        thrown(IllegalArgumentException)

        when:
        msg.putByte(6, (byte) 99)
        Frames.template(msg, 0, msg.capacity())

        then:
        thrown(IllegalArgumentException)
    }

    def "撤单幂等且保留原订单身份"() {
        given:
        def ledger = new Ledger()
        ledger.place(order(42))

        expect:
        ledger.cancel(77, 3) == Result.NOT_FOUND
        ledger.cancel(77, 2) == Result.CANCELLED
        ledger.cancel(77, 2) == Result.ALREADY_CANCELLED
        ledger.place(order(42)) == Result.ALREADY_CANCELLED
        ledger.place(order(43)) == Result.CONFLICT
        ledger.revision() == 2
    }

    def "拒绝校验和错误的快照"() {
        given:
        def restore = new OrderSnapshot(new Ledger())
        def header = new UnsafeBuffer(new byte[Frames.HEADER + CheckpointEncoder.BLOCK_LENGTH])
        new CheckpointEncoder().wrapAndApplyHeader(header, 0, new MessageHeaderEncoder())
            .count(1).seconds(0).timer(0).position(1024)
        restore.accept(header, 0, header.capacity())
        def msg = Frames.newOrder(0, 0, order(42))
        restore.accept(msg, 0, msg.capacity())

        when:
        restore.accept(new UnsafeBuffer(new byte[8]), 0, 8)

        then:
        thrown(IllegalStateException)
    }
    private static UnsafeBuffer checkpoint(int count) {
        def frame = new UnsafeBuffer(new byte[Frames.HEADER + CheckpointEncoder.BLOCK_LENGTH])
        new CheckpointEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder())
            .count(count).seconds(30).timer(512).position(1024)
        frame
    }

    private static void loadFrames(OrderSnapshot snapshot, UnsafeBuffer... frames) {
        def crc = new CRC32C()
        frames.each { frame ->
            crc.update(frame.byteArray())
            snapshot.accept(frame, 0, frame.capacity())
        }
        def trailer = new UnsafeBuffer(new byte[Long.BYTES])
        trailer.putLong(0, crc.value, LITTLE_ENDIAN)
        snapshot.accept(trailer, 0, trailer.capacity())
    }

    def "旧版快照还原原单和撤单，并保留定时器及快照位置"() {
        given:
        def ledger = new Ledger()
        def snapshot = new OrderSnapshot(ledger)
        def legacy = new UnsafeBuffer(new byte[Frames.HEADER + LegacyCommandEncoder.BLOCK_LENGTH])
        new LegacyCommandEncoder().wrapAndApplyHeader(legacy, 0, new MessageHeaderEncoder())
            .action(Action.PLACE).orderId(77).memberId(2).symbolId(1).price(42).quantity(100)
            .timestamp(1000).side(Side.SELL).orderType(OrderType.LIMIT).timeInForce(TimeInForce.IOC)

        when:
        loadFrames(snapshot, checkpoint(1), legacy, Frames.cancelOrder(0, 77, 2))

        then:
        snapshot.finish() == new OrderSnapshot.Metadata(1, 30, 512, 1024)
        ledger.place(order(42)) == Result.ALREADY_CANCELLED
        ledger.place(order(43)) == Result.CONFLICT
    }

    def "空账本快照只包含快照头和校验尾帧"() {
        given:
        def snapshot = new OrderSnapshot(new Ledger())

        when:
        loadFrames(snapshot, checkpoint(0))

        then:
        snapshot.finish().count() == 0
    }

    def "已读完原单但缺少校验尾帧时不能完成恢复"() {
        given:
        def snapshot = new OrderSnapshot(new Ledger())
        def header = checkpoint(1)
        def frame = Frames.newOrder(0, 0, order(42))
        snapshot.accept(header, 0, header.capacity())
        snapshot.accept(frame, 0, frame.capacity())

        when:
        snapshot.finish()

        then:
        thrown(IllegalStateException)
    }
}
