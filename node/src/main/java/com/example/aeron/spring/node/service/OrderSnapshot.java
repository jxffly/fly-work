package com.example.aeron.spring.node.service;

import com.example.aeron.spring.common.constants.SnapshotInterval;
import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.protocol.utils.Frames;
import com.example.aeron.spring.wire.*;
import io.aeron.ExclusivePublication;
import io.aeron.Image;
import io.aeron.Publication;
import io.aeron.cluster.service.Cluster;
import org.agrona.DirectBuffer;
import org.agrona.concurrent.UnsafeBuffer;

import java.util.zip.CRC32C;

import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static com.example.aeron.spring.protocol.utils.Frames.HEADER;

/**
 * 保存和还原订单服务在某个集群日志位置的状态。每次保存或恢复都新建一个 OrderSnapshot。
 *
 * <p>建议先看 save 写出的帧顺序，再看 accept 如何按同一顺序读取。
 * 例如账本有订单 A 和 B，且 A 已撤单，快照中依次存放
 * {@code Checkpoint(count=2) → 原单 A → 原单 B → 撤单 A → CRC32C}。
 * 保留已撤销的原单，才能在重启后识别重复下单和同一订单号的参数冲突。
 *
 * <p>OrderService.onStart 通过 load 还原快照。快照之后的增量日志由 Aeron 负责重放，
 * 下单、撤单等指令仍通过 onSessionMessage 执行。这里无需自行查找录制文件或移动重放位置。
 */
final class OrderSnapshot {
    private final Ledger ledger;
    private final CRC32C crc = new CRC32C();
    // 复用临时数组，按收到的原始字节计算校验值。容量需覆盖新旧两种订单帧。
    private final byte[] scratch = new byte[HEADER + Math.max(LegacyCommandDecoder.BLOCK_LENGTH, NewOrderEncoder.BLOCK_LENGTH)];
    private Metadata metadata;
    private boolean verified;

    /** count 只统计原单。timer 是定时器关联 ID，position 是快照时的集群日志位置，仅用于核对。 */
    record Metadata(int count, int seconds, long timer, long position) {
        Metadata {
            boolean validInterval = seconds == SnapshotInterval.UNINITIALIZED || SnapshotInterval.isConfigurable(seconds);
            boolean enabled = seconds > SnapshotInterval.DISABLED;
            if (count < 0 || !validInterval || enabled != (timer > 0))
                throw new IllegalStateException("Bad snapshot metadata");
        }
    }

    OrderSnapshot(Ledger ledger) { this.ledger = ledger; }

    /**
     * 从 Aeron 提供的快照流读取数据。恢复过程中会逐步写入账本，
     * 因此遇到损坏或截断必须让启动失败，不能带着部分状态继续处理指令。
     */
    Metadata load(Cluster cluster, Image image) {
        while (!image.isEndOfStream()) {
            // 每次最多读 64 个分片。当前快照使用短定长帧，每个分片可直接交给 accept。
            // 暂时读不到数据时 n 为 0，按集群空闲策略等待，只有流结束才退出循环。
            int n = image.poll((b, o, l, h) -> accept(b, o, l), 64);
            if (image.isClosed() && !image.isEndOfStream()) throw new IllegalStateException("Closed snapshot");
            cluster.idleStrategy().idle(n);
        }
        // 即使流正常结束，也可能缺少最后一帧校验值。
        return finish();
    }

    Metadata finish() {
        if (!verified) throw new IllegalStateException("Incomplete snapshot");
        return metadata;
    }

    /** 先按快照头中的数量读满原单，再应用撤单标记。只有尾帧不带 SBE 头。 */
    void accept(DirectBuffer buffer, int offset, int length) {
        if (verified) throw new IllegalStateException("Unexpected snapshot frame");
        if (metadata == null) {
            metadata = readMetadata(buffer, offset, length);
        } else if (ledger.size() < metadata.count()) {
            readOrder(buffer, offset, length);
        } else if (length == Long.BYTES) {
            if (buffer.getLong(offset, LITTLE_ENDIAN) != crc.getValue())
                throw new IllegalStateException("Snapshot checksum mismatch");
            verified = true;
            return;
        } else {
            readCancellation(buffer, offset, length);
        }

        // 只校验当前帧的原始字节（含 SBE 头），不包含上面已经返回的 CRC32C 尾帧。
        buffer.getBytes(offset, scratch, 0, length);
        crc.update(scratch, 0, length);
    }

    private static Metadata readMetadata(DirectBuffer buffer, int offset, int length) {
        Frames.check(buffer, offset, length, CheckpointDecoder.TEMPLATE_ID);
        var meta = new CheckpointDecoder().wrap(buffer, offset + HEADER, CheckpointDecoder.BLOCK_LENGTH,
            CheckpointDecoder.SCHEMA_VERSION);
        return new Metadata(meta.count(), meta.seconds(), meta.timer(), meta.position());
    }

    private void readOrder(DirectBuffer buffer, int offset, int length) {
        int body = offset + HEADER;
        Order order = switch (Frames.template(buffer, offset, length)) {
            case NewOrderDecoder.TEMPLATE_ID -> Order.from(new NewOrderDecoder().wrap(
                buffer, body, NewOrderDecoder.BLOCK_LENGTH, NewOrderDecoder.SCHEMA_VERSION));
            case LegacyCommandDecoder.TEMPLATE_ID -> {
                // 旧快照用通用指令保存原单，只允许 PLACE。
                var command = new LegacyCommandDecoder().wrap(buffer, body,
                    LegacyCommandDecoder.BLOCK_LENGTH, LegacyCommandDecoder.SCHEMA_VERSION);
                if (command.action() != Action.PLACE) throw new IllegalStateException("Bad legacy order");
                yield Order.from(command);
            }
            default -> throw new IllegalStateException("Expected order");
        };
        // 快照中的原单必须唯一，重复记录不能按客户端重试处理。
        if (ledger.place(order) != Result.CREATED) throw new IllegalStateException("Duplicate snapshot order");
    }

    private void readCancellation(DirectBuffer buffer, int offset, int length) {
        Frames.check(buffer, offset, length, CancelOrderDecoder.TEMPLATE_ID);
        var cancel = new CancelOrderDecoder().wrap(buffer, offset + HEADER,
            CancelOrderDecoder.BLOCK_LENGTH, CancelOrderDecoder.SCHEMA_VERSION);
        if (ledger.cancel(cancel.orderId(), cancel.memberId()) != Result.CANCELLED)
            throw new IllegalStateException("Invalid snapshot cancellation");
    }

    /** 由 OrderService.onTakeSnapshot 调用，按恢复端约定的顺序写入完整账本。 */
    void save(Cluster cluster, ExclusivePublication out, int interval, long scheduled) {
        var meta = new UnsafeBuffer(new byte[HEADER + CheckpointEncoder.BLOCK_LENGTH]);
        new CheckpointEncoder().wrapAndApplyHeader(meta, 0, new MessageHeaderEncoder())
            .count(ledger.size()).seconds(interval).timer(scheduled).position(cluster.logPosition());
        push(cluster, out, meta);
        // 第一遍按账本插入顺序写出全部原单。快照没有客户端回执，快照间隔也已保存在头中，
        // 所以 writeOrder 的 correlationId 和 initialSnapshotSeconds 都填 0。
        var frame = new UnsafeBuffer(new byte[HEADER + NewOrderEncoder.BLOCK_LENGTH]);
        var encoder = new NewOrderEncoder();
        var header = new MessageHeaderEncoder();
        for (var order : ledger.entries()) {
            Frames.writeOrder(frame, encoder, header, 0, 0, order);
            push(cluster, out, frame);
        }
        // 第二遍仍按原单顺序写撤单标记，避免依赖撤单集合的哈希遍历顺序。
        for (var order : ledger.entries()) {
            if (ledger.cancelled(order.orderId()))
                push(cluster, out, Frames.cancelOrder(0, order.orderId(), order.memberId()));
        }
        // 保持现有格式，用小端 long 保存 CRC32C。尾帧本身不参与校验。
        var end = new UnsafeBuffer(new byte[Long.BYTES]);
        end.putLong(0, crc.getValue(), LITTLE_ENDIAN);
        offer(cluster, out, end);
    }

    private void push(Cluster cluster, ExclusivePublication out, UnsafeBuffer data) {
        crc.update(data.byteArray());
        offer(cluster, out, data);
    }

    /** 只重试发送，避免背压时把同一帧重复计入校验值。 */
    private static void offer(Cluster cluster, ExclusivePublication out, UnsafeBuffer data) {
        for (;;) {
            long sent = out.offer(data);
            if (sent > 0) return;
            if (sent != Publication.BACK_PRESSURED && sent != Publication.ADMIN_ACTION)
                throw new IllegalStateException("Snapshot publication " + sent);
            cluster.idleStrategy().idle();
        }
    }
}
