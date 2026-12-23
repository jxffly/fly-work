package com.example.aeron.spring.autoconfigure.client;

import com.example.aeron.spring.autoconfigure.config.ClientSettings;
import com.example.aeron.spring.autoconfigure.config.Topology;
import com.example.aeron.spring.common.constants.LogConst;
import com.example.aeron.spring.common.constants.SnapshotInterval;
import com.example.aeron.spring.protocol.codec.CommandEncoder;
import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.protocol.utils.Frames;
import com.example.aeron.spring.wire.MessageHeaderDecoder;
import com.example.aeron.spring.wire.OrderReportDecoder;
import com.example.aeron.spring.wire.Result;
import io.aeron.cluster.client.AeronCluster;
import io.aeron.cluster.client.EgressListener;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.aeron.logbuffer.Header;
import lombok.extern.slf4j.Slf4j;
import org.agrona.DirectBuffer;

import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;

/** Only the owner thread touches Aeron, the retry slot and the correlation map. */
@Slf4j(topic = LogConst.SERVER_LOG)
public final class TradingClient implements AutoCloseable {
    /**
     * 集群指令回执
     * 返回订单或集群管理指令的执行结果。
     * @module gateway
     * @author Codex
     * @date 2026/12/18
     *
     * @param correlationId 当前客户端实例内关联请求与回执的编号，重试时可能变化
     * @param orderId 订单号，集群管理指令返回 0
     * @param result 指令执行结果，具体取值见各接口说明，参见 {@link Result}
     * @param count 累计接收的唯一订单数，包含已撤订单
     * @param intervalSeconds 自动快照检查间隔，单位秒。-1 未初始化，0 停用
     * @param position 执行指令时的集群日志位置
     * @param leaderId 当前 Leader 节点编号
     */
    public record Reply(
        long correlationId,
        long orderId,
        Result result,
        int count,
        int intervalSeconds,
        long position,
        int leaderId
    ) {}
    private final ClientSettings settings;
    private final Topology topology;
    private final ClientIngress ingress;
    private final MessageHeaderDecoder header = new MessageHeaderDecoder();
    private final OrderReportDecoder report = new OrderReportDecoder();
    private final Thread owner = Thread.ofPlatform().name("trading-ingress").unstarted(this::run);
    private volatile boolean closed;
    private volatile int leader = -1;
    private final EgressListener listener = new EgressListener() {
        @Override
        public void onNewLeader(long sessionId, long termId, int leaderId, String endpoints) {
            // 同一次 pollEgress 可能紧接着收到回执，必须在回调中更新 Leader。
            leader = leaderId;
            log.info("Leader changed sessionId={} termId={} leaderId={}", sessionId, termId, leaderId);
        }

        @Override
        public void onMessage(long sessionId, long timestamp, DirectBuffer buffer, int offset, int length, Header header) {
            receive(buffer, offset, length);
        }
    };

    public TradingClient(Topology topology, ClientSettings settings) {
        this.topology = topology;
        this.settings = settings;
        ingress = new ClientIngress(settings.queueCapacity(), settings.maxInFlight());
    }

    public void start() { owner.start(); }
    public int leader() { return leader; }

    public CompletableFuture<Reply> place(Order order) {
        Objects.requireNonNull(order);
        return send((encoder, id) -> encoder.newOrder(id, settings.initialSnapshotSeconds(), order));
    }

    public CompletableFuture<Reply> cancel(long orderId, long memberId) {
        return send((encoder, id) -> encoder.cancelOrder(id, orderId, memberId));
    }

    public CompletableFuture<Reply> status() { return send(CommandEncoder::queryStatus); }
    public CompletableFuture<Reply> snapshot() { return send(CommandEncoder::takeSnapshot); }
    public CompletableFuture<Reply> configure(int seconds) {
        if (!SnapshotInterval.isConfigurable(seconds)) throw new IllegalArgumentException("Invalid interval");
        return send((encoder, id) -> encoder.snapshotConfig(id, seconds));
    }

    private CompletableFuture<Reply> send(ClientIngress.Command command) {
        if (closed || leader < 0) throw new IllegalStateException("No session");
        var future = ingress.submit(command, System.nanoTime() + settings.requestTimeout().toNanos());
        LockSupport.unpark(owner);
        // 超时只结束调用方的等待，已提交的订单仍可能被集群接受。重试下单须沿用原订单号和原参数。
        return future.orTimeout(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    private void run() {
        try (var media = MediaDriver.launchEmbedded(new MediaDriver.Context()
            .threadingMode(ThreadingMode.SHARED).dirDeleteOnShutdown(true))) {
            while (!closed) {
                var ctx = new AeronCluster.Context().aeronDirectoryName(media.aeronDirectoryName())
                    .ingressChannel("aeron:udp").ingressEndpoints(topology.endpoints())
                    .egressChannel("aeron:udp?endpoint=" + settings.egress())
                    .messageTimeoutNs(settings.connectTimeout().toNanos()).egressListener(listener);
                try (var session = AeronCluster.connect(ctx)) {
                    drive(session);
                } catch (Exception e) {
                    if (!closed) log.warn("Session lost: {}", e.toString());
                } finally {
                    disconnect();
                }
                if (!closed) LockSupport.parkNanos(settings.reconnectDelay().toNanos());
            }
        } finally {
            closed = true;
            disconnect();
        }
    }

    private void drive(AeronCluster session) {
        ClientIngress.Offer offer = session::offer;
        leader = session.leaderMemberId();
        log.info("Connected to leader {} sessionId={}", leader, session.clusterSessionId());
        long nextHeartbeat = System.nanoTime();
        while (!closed && !session.isClosed()) {
            // AeronCluster 在轮询中处理选主和连接超时。旧 Publication 关闭时仍需继续轮询。
            int work = session.pollEgress();
            if (session.isClosed()) return;
            long now = System.nanoTime();
            if (now >= nextHeartbeat && session.sendKeepAlive()) {
                nextHeartbeat = now + TimeUnit.MILLISECONDS.toNanos(500);
            }
            int expired = ingress.expire(now);
            if (expired > 0) {
                log.warn("Receipt timeout leaderId={} expired={} pending={}", leader, expired, ingress.inFlight());
            }
            int sent = ingress.drain(offer);
            if (sent < 0) return;
            if (work + sent == 0) LockSupport.parkNanos(100_000);
        }
    }

    private void receive(DirectBuffer b, int off, int len) {
        Frames.check(b, off, len, OrderReportDecoder.TEMPLATE_ID, header);
        var r = report.wrap(b, off + Frames.HEADER, OrderReportDecoder.BLOCK_LENGTH,
            OrderReportDecoder.SCHEMA_VERSION);
        // 回执按关联编号匹配请求。回调结束后 Aeron 可复用缓冲区，只把解码后的值交给调用方。
        var future = ingress.remove(r.correlationId());
        if (future != null) future.complete(new Reply(r.correlationId(), r.orderId(), r.result(),
            r.count(), r.seconds(), r.position(), leader));
    }

    private void disconnect() {
        leader = -1;
        ingress.disconnect();
    }

    public void close() throws InterruptedException {
        closed = true;
        LockSupport.unpark(owner);
        owner.join(settings.connectTimeout().plusSeconds(5));
    }
}
