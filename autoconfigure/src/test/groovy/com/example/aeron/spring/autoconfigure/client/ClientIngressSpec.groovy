package com.example.aeron.spring.autoconfigure.client

import spock.lang.Specification
import com.example.aeron.spring.autoconfigure.config.ClientSettings
import com.example.aeron.spring.autoconfigure.config.Topology
import com.example.aeron.spring.wire.MessageHeaderEncoder
import com.example.aeron.spring.wire.OrderReportEncoder
import com.example.aeron.spring.wire.Result
import org.agrona.concurrent.UnsafeBuffer
import java.time.Duration
import com.example.aeron.spring.protocol.utils.Frames
import com.example.aeron.spring.wire.CancelOrderDecoder
import com.example.aeron.spring.wire.QueryStatusDecoder
import io.aeron.Publication

import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeoutException
import java.util.concurrent.TimeUnit

class ClientIngressSpec extends Specification {
    private static final ClientIngress.Command STATUS = { encoder, id -> encoder.queryStatus(id) }
    private static final ClientIngress.Command SNAPSHOT = { encoder, id -> encoder.takeSnapshot(id) }

    def "背压重试复用原帧和关联编号，回执可乱序到达"() {
        given:
        def ingress = new ClientIngress(2, 2)
        int encodes = 0
        def first = ingress.submit({ encoder, id ->
            encodes++
            encoder.cancelOrder(id, 42, 7)
        }, Long.MAX_VALUE)
        def second = ingress.submit(STATUS, Long.MAX_VALUE)

        when:
        ingress.submit(SNAPSHOT, Long.MAX_VALUE)

        then:
        thrown(RejectedExecutionException)
        encodes == 0

        when:
        def original
        int blocked = ingress.drain { buffer, offset, length ->
            original = buffer
            assert Frames.template(buffer, offset, length) == CancelOrderDecoder.TEMPLATE_ID
            Publication.BACK_PRESSURED
        }

        then:
        blocked == 0
        ingress.inFlight() == 0

        when:
        int sent = ingress.drain { buffer, offset, length ->
            assert buffer.is(original)
            int type = Frames.template(buffer, offset, length)
            if (ingress.inFlight() == 0) {
                assert type == CancelOrderDecoder.TEMPLATE_ID
                def cancel = new CancelOrderDecoder().wrap(buffer, offset + Frames.HEADER,
                    CancelOrderDecoder.BLOCK_LENGTH, CancelOrderDecoder.SCHEMA_VERSION)
                assert cancel.correlationId() == 1
                assert cancel.orderId() == 42
            } else {
                assert type == QueryStatusDecoder.TEMPLATE_ID
                assert new QueryStatusDecoder().wrap(buffer, offset + Frames.HEADER,
                    QueryStatusDecoder.BLOCK_LENGTH, QueryStatusDecoder.SCHEMA_VERSION).correlationId() == 2
            }
            1L
        }

        then:
        sent == 2
        encodes == 1
        ingress.remove(2).is(second)
        ingress.remove(1).is(first)
        ingress.remove(1) == null
    }

    def "断开连接使在途、重试和排队请求全部失败且不复用编号"() {
        given:
        def ingress = new ClientIngress(3, 2)
        def sent = ingress.submit(STATUS, Long.MAX_VALUE)
        def retry = ingress.submit(SNAPSHOT, Long.MAX_VALUE)
        def queued = ingress.submit(STATUS, Long.MAX_VALUE)

        when:
        int result = ingress.drain { b, o, l -> ingress.inFlight() == 0 ? 1L : Publication.MAX_POSITION_EXCEEDED }
        ingress.disconnect()

        then:
        result == -1
        sent.isCompletedExceptionally()
        retry.isCompletedExceptionally()
        queued.isCompletedExceptionally()

        when:
        def next = ingress.submit(STATUS, Long.MAX_VALUE)

        then:
        ingress.drain({ b, o, l -> 1L }) == 1
        ingress.remove(1) == null
        ingress.remove(3).is(next)
    }

    def "取消重试后下一请求不会误发旧帧"() {
        given:
        def ingress = new ClientIngress(2, 1)
        def cancelled = ingress.submit(SNAPSHOT, Long.MAX_VALUE)

        expect:
        ingress.drain({ b, o, l -> Publication.ADMIN_ACTION }) == 0

        when:
        cancelled.cancel(false)
        def next = ingress.submit(STATUS, Long.MAX_VALUE)
        int sent = ingress.drain { b, o, l ->
            assert Frames.template(b, o, l) == QueryStatusDecoder.TEMPLATE_ID
            1L
        }

        then:
        sent == 1
        ingress.remove(2).is(next)
    }

    def "单笔超时释放在途额度，迟到回执不影响其他请求，先入队先到期=#ordered，调用方已超时=#done"() {
        given:
        def ingress = new ClientIngress(3, 2)
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1)
        def first = ingress.submit(STATUS, ordered ? deadline : Long.MAX_VALUE)
        def second = ingress.submit(STATUS, ordered ? Long.MAX_VALUE : deadline)
        def queued = ingress.submit(STATUS, Long.MAX_VALUE)
        def expired = ordered ? first : second
        def active = ordered ? second : first
        assert ingress.drain({ b, o, l -> 1L }) == 2
        if (done) expired.completeExceptionally(new TimeoutException())

        when:
        int count = ingress.expire(deadline)

        then:
        count == 1
        ingress.expire(deadline) == 0
        ingress.inFlight() == 1
        expired.isCompletedExceptionally()
        !active.isDone()
        !queued.isDone()
        ingress.remove(ordered ? 1 : 2) == null
        ingress.drain({ b, o, l -> 1L }) == 1
        ingress.remove(ordered ? 2 : 1).is(active)
        ingress.remove(3).is(queued)

        where:
        ordered | done
        true    | false
        false   | false
        true    | true
        false   | true
    }

    def "连续背压后遇到管理操作和 Leader 切换，保留同一帧直到发送成功"() {
        given:
        def ingress = new ClientIngress(1, 1)
        int encodes = 0
        def future = ingress.submit({ encoder, id ->
            encodes++
            encoder.queryStatus(id)
        }, Long.MAX_VALUE)
        def expected = Frames.queryStatus(1)

        when:
        def results = ([Publication.BACK_PRESSURED] * 100) +
                [Publication.ADMIN_ACTION, Publication.NOT_CONNECTED, Publication.CLOSED]
        results.each { result ->
            assert ingress.drain({ b, o, l ->
                assert l == expected.capacity()
                byte[] bytes = new byte[l]
                b.getBytes(o, bytes)
                assert Arrays.equals(bytes, expected.byteArray())
                result
            }) == 0
        }

        then:
        !future.isDone()
        ingress.inFlight() == 0
        ingress.drain({ b, o, l -> 1L }) == 1
        encodes == 1
        ingress.remove(1).is(future)
    }
    def "连续多批回执全部超时后仍能发送新请求，过期编号不会复用"() {
        given:
        def ingress = new ClientIngress(2, 2)
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1)

        when:
        3.times { i ->
            def batch = [ingress.submit(STATUS, deadline + i), ingress.submit(STATUS, deadline + i)]
            assert ingress.drain({ b, o, l -> 1L }) == 2
            assert ingress.expire(deadline + i - 1) == 0
            assert ingress.expire(deadline + i) == 2
            assert batch.every { it.isCompletedExceptionally() }
            assert ingress.inFlight() == 0
        }
        def next = ingress.submit(STATUS, Long.MAX_VALUE)

        then:
        ingress.drain({ b, o, l -> 1L }) == 1
        ingress.remove(6) == null
        ingress.remove(7).is(next)
    }

    def "同一轮先收到 Leader 变更再收到回执时使用新 Leader 编号"() {
        given:
        def settings = new ClientSettings('127.0.0.1:0', 2, 2, Duration.ofSeconds(5),
                Duration.ofSeconds(3), Duration.ofMillis(500), 60)
        def client = new TradingClient(new Topology(null, 31000), settings)
        def listener = client.@listener
        listener.onNewLeader(11, 1, 0, '')
        def reply = client.status()
        assert client.@ingress.drain({ b, o, l -> 1L }) == 1
        def report = new UnsafeBuffer(new byte[Frames.HEADER + OrderReportEncoder.BLOCK_LENGTH])
        new OrderReportEncoder().wrapAndApplyHeader(report, 0, new MessageHeaderEncoder())
                .correlationId(1).result(Result.OK)

        when:
        listener.onNewLeader(11, 2, 1, '')
        listener.onMessage(11, 100, report, 0, report.capacity(), null)

        then:
        reply.getNow(null).leaderId() == 1
        client.leader() == 1
    }
}
