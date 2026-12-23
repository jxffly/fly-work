package com.example.aeron.spring.protocol.utils;

import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.wire.*;
import org.agrona.DirectBuffer;
import org.agrona.concurrent.UnsafeBuffer;

public final class Frames {
    private Frames() {}
    public static final int HEADER = MessageHeaderEncoder.ENCODED_LENGTH;

    public static int template(DirectBuffer data, int offset, int size) {
        return template(data, offset, size, new MessageHeaderDecoder());
    }

    public static int template(DirectBuffer data, int offset, int size, MessageHeaderDecoder header) {
        if (size < HEADER || offset < 0 || size > data.capacity() - offset)
            throw new IllegalArgumentException("Truncated SBE frame");
        var h = header.wrap(data, offset);
        int block = switch (h.templateId()) {
            case LegacyCommandDecoder.TEMPLATE_ID -> LegacyCommandDecoder.BLOCK_LENGTH;
            case OrderReportDecoder.TEMPLATE_ID -> OrderReportDecoder.BLOCK_LENGTH;
            case CheckpointDecoder.TEMPLATE_ID -> CheckpointDecoder.BLOCK_LENGTH;
            case NewOrderDecoder.TEMPLATE_ID -> NewOrderDecoder.BLOCK_LENGTH;
            case CancelOrderDecoder.TEMPLATE_ID -> CancelOrderDecoder.BLOCK_LENGTH;
            case QueryStatusDecoder.TEMPLATE_ID -> QueryStatusDecoder.BLOCK_LENGTH;
            case SnapshotConfigDecoder.TEMPLATE_ID -> SnapshotConfigDecoder.BLOCK_LENGTH;
            case TakeSnapshotDecoder.TEMPLATE_ID -> TakeSnapshotDecoder.BLOCK_LENGTH;
            default -> throw new IllegalArgumentException("Unknown SBE template");
        };
        if (h.schemaId() != NewOrderDecoder.SCHEMA_ID || h.version() != NewOrderDecoder.SCHEMA_VERSION ||
            size != HEADER + block || h.blockLength() != block)
            throw new IllegalArgumentException("Invalid SBE header");
        return h.templateId();
    }

    public static void check(DirectBuffer data, int offset, int size, int expected) {
        check(data, offset, size, expected, new MessageHeaderDecoder());
    }

    public static void check(DirectBuffer data, int offset, int size, int expected, MessageHeaderDecoder header) {
        if (template(data, offset, size, header) != expected) throw new IllegalArgumentException("Unexpected template");
    }

    public static UnsafeBuffer newOrder(long correlationId, int seconds, Order order) {
        var frame = new UnsafeBuffer(new byte[HEADER + NewOrderEncoder.BLOCK_LENGTH]);
        writeOrder(frame, new NewOrderEncoder(), new MessageHeaderEncoder(), correlationId, seconds, order);
        return frame;
    }

    public static void writeOrder(UnsafeBuffer frame, NewOrderEncoder c, MessageHeaderEncoder header,
                                  long correlationId, int seconds, Order order) {
        c.wrapAndApplyHeader(frame, 0, header).correlationId(correlationId).initialSnapshotSeconds(seconds)
            .orderId(order.orderId()).memberId(order.memberId()).symbolId(order.symbolId())
            .price(order.price()).quantity(order.quantity()).timestamp(order.timestamp())
            .side(order.side()).orderType(order.orderType()).timeInForce(order.timeInForce());
    }

    public static UnsafeBuffer cancelOrder(long correlationId, long orderId, long memberId) {
        var frame = new UnsafeBuffer(new byte[HEADER + CancelOrderEncoder.BLOCK_LENGTH]);
        new CancelOrderEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder()).correlationId(correlationId).orderId(orderId).memberId(memberId);
        return frame;
    }

    public static UnsafeBuffer queryStatus(long correlationId) {
        var frame = new UnsafeBuffer(new byte[HEADER + QueryStatusEncoder.BLOCK_LENGTH]);
        new QueryStatusEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder()).correlationId(correlationId);
        return frame;
    }

    public static UnsafeBuffer snapshotConfig(long correlationId, int seconds) {
        var frame = new UnsafeBuffer(new byte[HEADER + SnapshotConfigEncoder.BLOCK_LENGTH]);
        new SnapshotConfigEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder()).correlationId(correlationId).seconds(seconds);
        return frame;
    }

    public static UnsafeBuffer takeSnapshot(long correlationId) {
        var frame = new UnsafeBuffer(new byte[HEADER + TakeSnapshotEncoder.BLOCK_LENGTH]);
        new TakeSnapshotEncoder().wrapAndApplyHeader(frame, 0, new MessageHeaderEncoder()).correlationId(correlationId);
        return frame;
    }
}
