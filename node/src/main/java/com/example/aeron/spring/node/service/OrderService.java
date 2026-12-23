package com.example.aeron.spring.node.service;

import com.example.aeron.spring.common.constants.LogConst;
import com.example.aeron.spring.common.constants.SnapshotInterval;
import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.protocol.utils.Frames;
import com.example.aeron.spring.wire.*;
import io.aeron.*;
import io.aeron.cluster.ClusterControl;
import io.aeron.cluster.codecs.CloseReason;
import io.aeron.cluster.service.*;
import io.aeron.logbuffer.Header;
import lombok.extern.slf4j.Slf4j;
import org.agrona.concurrent.UnsafeBuffer;
import org.agrona.DirectBuffer;
import org.springframework.stereotype.Service;

import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;

import static com.example.aeron.spring.common.constants.LogConst.dataLog;

@Slf4j(topic = LogConst.SERVER_LOG)
@Service
final class OrderService implements ClusteredService {
    private final Ledger ledger = new Ledger();
    private final SessionCommands commands = new SessionCommands();
    private final OrderReportEncoder report = new OrderReportEncoder();
    private final MessageHeaderEncoder reportHeader = new MessageHeaderEncoder();
    private final UnsafeBuffer ack = new UnsafeBuffer(new byte[Frames.HEADER + OrderReportEncoder.BLOCK_LENGTH]);
    private Cluster cluster;
    private long timer;
    private int interval = SnapshotInterval.UNINITIALIZED;
    private long persisted;
    // 仅发布已完成的指令位置，管理线程不直接访问集群线程的 Ledger 或 Cluster。
    private volatile long lastCommandPosition = Aeron.NULL_VALUE;

    long lastCommandPosition() { return lastCommandPosition; }

    public void onStart(Cluster cluster, Image image) {
        this.cluster = cluster;
        // 无快照时从空账本开始。有快照时先还原账本，后续日志由 Aeron 从快照位置接着重放。
        if (image == null) return;
        var metadata = new OrderSnapshot(ledger).load(cluster, image);
        interval = metadata.seconds();
        timer = metadata.timer();
        persisted = ledger.revision();
        log.info("Restored orders={} position={} interval={}", ledger.size(), metadata.position(), interval);
    }

    public void onSessionMessage(ClientSession session, long time, DirectBuffer b, int off, int len, Header h) {
        SessionCommands.Strategy strategy;
        try {
            strategy = commands.decode(b, off, len);
        } catch (IllegalArgumentException | NoSuchElementException exception) {
            log.warn("Invalid session command correlationId={} position={} offset={} length={}",
                commands.correlationId(), cluster.logPosition(), off, len, exception);
            respond(session, commands.correlationId(), 0, Result.INVALID);
            return;
        }

        // 所有副本都执行指令。执行异常必须交给集群处理，不能当作非法输入吞掉。
        Result result = strategy.execute(this, time);
        lastCommandPosition = cluster.logPosition();
        long correlationId = commands.correlationId();
        long orderId = strategy.orderId();
        if (strategy.operation() != null && session != null && cluster.role() == Cluster.Role.LEADER) {
            dataLog.info("{}|{}|{}|{}|{}|{}", strategy.operation(), session.id(), correlationId, orderId, result, cluster.logPosition());
        }
        respond(session, correlationId, orderId, result);
    }

    Result place(Order order, int seconds, long time) {
        // 首次配置取自复制日志中的下单指令，避免各节点按本地配置算出不同的触发时间。
        if (interval == SnapshotInterval.UNINITIALIZED) configure(seconds, time);
        return ledger.place(order);
    }

    Result cancel(long orderId, long memberId) {
        return ledger.cancel(orderId, memberId);
    }

    private void respond(ClientSession session, long correlationId, long order, Result result) {
        if (session == null || cluster.role() != Cluster.Role.LEADER) return;
        report.wrapAndApplyHeader(ack, 0, reportHeader)
            .correlationId(correlationId).orderId(order).result(result).count(ledger.size()).seconds(interval)
            .position(cluster.logPosition());
        for (int attempt = 0; attempt < 32; attempt++) {
            long sent = session.offer(ack, 0, ack.capacity());
            if (sent > 0) return;
            if (sent != Publication.BACK_PRESSURED && sent != Publication.ADMIN_ACTION) break;
            Thread.onSpinWait();
        }
        log.warn("Undelivered receipt session={} correlationId={}", session.id(), correlationId);
    }

    void configure(int seconds, long time) {
        if (interval == seconds) return;
        if (timer != 0) while (!cluster.cancelTimer(timer)) cluster.idleStrategy().idle();
        interval = seconds;
        schedule(time);
        log.info("Snapshot interval={} position={}", interval, cluster.logPosition());
    }

    private void schedule(long time) {
        // 用日志位置标识本轮定时器，用事件时间计算截止时间，让各副本重放时得到相同结果。
        timer = interval > SnapshotInterval.DISABLED ? cluster.logPosition() : 0;
        if (timer == 0) return;
        long deadline = time + cluster.timeUnit().convert(interval, TimeUnit.SECONDS);
        while (!cluster.scheduleTimer(timer, deadline)) cluster.idleStrategy().idle();
    }

    public void onTimerEvent(long id, long time) {
        // 重新配置后，旧定时器的到期事件可能已进入日志，不能让它再次启动调度。
        if (id != timer || interval <= SnapshotInterval.DISABLED) return;
        schedule(time);
        // 先续约下一轮检查，即使本轮账本没有变化也能继续调度。
        if (ledger.revision() != persisted) requestSnapshot("timer");
    }

    Result requestSnapshot(String trigger) {
        if (cluster.role() != Cluster.Role.LEADER) return Result.BUSY;
        var toggle = ClusterControl.findControlToggle(cluster.aeron().countersReader(), cluster.context().clusterId());
        // 控制开关只表示触发请求已受理，已保存的版本号在 onTakeSnapshot 写完后才更新。
        boolean accepted = toggle != null && ClusterControl.ToggleState.SNAPSHOT.toggle(toggle);
        log.info("Snapshot trigger={} accepted={} position={}", trigger, accepted, cluster.logPosition());
        return accepted ? Result.ACCEPTED : Result.BUSY;
    }

    public void onTakeSnapshot(ExclusivePublication out) {
        new OrderSnapshot(ledger).save(cluster, out, interval, timer);
        persisted = ledger.revision();
        log.info("Snapshot written orders={} position={}", persisted, cluster.logPosition());
    }

    public void onRoleChange(Cluster.Role next) {
        log.info("Role={} orders={}", next, ledger.size());
    }

    @Override
    public void onSessionOpen(ClientSession session, long timestamp) {
        log.info("Session opened sessionId={} role={} position={} timestamp={}",
            session.id(), cluster.role(), cluster.logPosition(), timestamp);
    }

    @Override
    public void onSessionClose(ClientSession session, long timestamp, CloseReason reason) {
        log.info("Session closed sessionId={} role={} reason={} position={} timestamp={}",
            session.id(), cluster.role(), reason, cluster.logPosition(), timestamp);
    }

    @Override
    public void onTerminate(Cluster cluster) {
        log.info("Service terminated role={} orders={} revision={} position={}",
            cluster.role(), ledger.size(), ledger.revision(), cluster.logPosition());
    }
}
