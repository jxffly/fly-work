package com.example.aeron.spring.protocol.codec;

import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.protocol.utils.Frames;
import com.example.aeron.spring.wire.*;
import org.agrona.DirectBuffer;
import org.agrona.concurrent.UnsafeBuffer;
import java.nio.ByteBuffer;

/** 单线程复用。每次编码返回实际帧长，buffer 中的内容仅在下次编码前有效。 */
public final class CommandEncoder {
    private final MessageHeaderEncoder header = new MessageHeaderEncoder();
    private final NewOrderEncoder place = new NewOrderEncoder();
    private final CancelOrderEncoder cancel = new CancelOrderEncoder();
    private final QueryStatusEncoder status = new QueryStatusEncoder();
    private final SnapshotConfigEncoder config = new SnapshotConfigEncoder();
    private final TakeSnapshotEncoder snapshot = new TakeSnapshotEncoder();
    private final UnsafeBuffer frame = new UnsafeBuffer(ByteBuffer.allocateDirect(Frames.HEADER +
        Math.max(NewOrderEncoder.BLOCK_LENGTH, Math.max(CancelOrderEncoder.BLOCK_LENGTH,
            Math.max(QueryStatusEncoder.BLOCK_LENGTH, Math.max(SnapshotConfigEncoder.BLOCK_LENGTH,
                TakeSnapshotEncoder.BLOCK_LENGTH))))));

    public DirectBuffer buffer() { return frame; }

    public int newOrder(long id, int seconds, Order order) {
        Frames.writeOrder(frame, place, header, id, seconds, order);
        return Frames.HEADER + place.encodedLength();
    }

    public int cancelOrder(long id, long orderId, long memberId) {
        cancel.wrapAndApplyHeader(frame, 0, header).correlationId(id).orderId(orderId).memberId(memberId);
        return Frames.HEADER + cancel.encodedLength();
    }

    public int queryStatus(long id) {
        status.wrapAndApplyHeader(frame, 0, header).correlationId(id);
        return Frames.HEADER + status.encodedLength();
    }

    public int snapshotConfig(long id, int seconds) {
        config.wrapAndApplyHeader(frame, 0, header).correlationId(id).seconds(seconds);
        return Frames.HEADER + config.encodedLength();
    }

    public int takeSnapshot(long id) {
        snapshot.wrapAndApplyHeader(frame, 0, header).correlationId(id);
        return Frames.HEADER + snapshot.encodedLength();
    }
}
