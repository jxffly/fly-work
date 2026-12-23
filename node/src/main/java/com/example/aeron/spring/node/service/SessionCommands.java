package com.example.aeron.spring.node.service;

import com.example.aeron.spring.common.constants.SnapshotInterval;
import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.protocol.utils.Frames;
import com.example.aeron.spring.wire.*;
import org.agrona.DirectBuffer;

/** 每个节点的集群线程独占解码器和策略。解码只准备参数，校验通过后才允许执行。 */
final class SessionCommands {
    interface Strategy {
        Result execute(OrderService service, long time);

        default long orderId() { return 0; }
        default String operation() { return null; }
    }

    private static final class Place implements Strategy {
        private Order order;
        private int seconds;

        public Result execute(OrderService service, long time) {
            return service.place(order, seconds, time);
        }

        @Override
        public long orderId() { return order.orderId(); }

        @Override
        public String operation() { return "place"; }
    }

    private static final class Cancel implements Strategy {
        private long orderId;
        private long memberId;

        public Result execute(OrderService service, long time) {
            return service.cancel(orderId, memberId);
        }

        @Override
        public long orderId() { return orderId; }

        @Override
        public String operation() { return "cancel"; }
    }

    private static final class Configure implements Strategy {
        private int seconds;

        public Result execute(OrderService service, long time) {
            service.configure(seconds, time);
            return Result.OK;
        }
    }

    private static final Strategy STATUS = (service, time) -> Result.OK;
    private static final Strategy SNAPSHOT = (service, time) -> service.requestSnapshot("manual");

    private final Place place = new Place();
    private final Cancel cancel = new Cancel();
    private final Configure configure = new Configure();
    private final MessageHeaderDecoder header = new MessageHeaderDecoder();
    private final NewOrderDecoder newOrder = new NewOrderDecoder();
    private final CancelOrderDecoder cancelOrder = new CancelOrderDecoder();
    private final QueryStatusDecoder queryStatusDecoder = new QueryStatusDecoder();
    private final SnapshotConfigDecoder config = new SnapshotConfigDecoder();
    private final TakeSnapshotDecoder takeSnapshotDecoder = new TakeSnapshotDecoder();
    private final LegacyCommandDecoder legacy = new LegacyCommandDecoder();
    private long correlationId;

    long correlationId() { return correlationId; }

    /** 返回的策略仅在当前回调内有效。坏帧不能沿用上一条指令的关联编号。 */
    Strategy decode(DirectBuffer buffer, int offset, int length) {
        correlationId = 0;
        int type = Frames.template(buffer, offset, length, header);
        int body = offset + Frames.HEADER;
        int block = header.blockLength();
        int version = header.version();
        return switch (type) {
            case NewOrderDecoder.TEMPLATE_ID -> {
                newOrder.wrap(buffer, body, block, version);
                correlate(newOrder.correlationId());
                place.seconds = checkedSeconds(newOrder.initialSnapshotSeconds());
                place.order = Order.from(newOrder);
                yield place;
            }
            case CancelOrderDecoder.TEMPLATE_ID -> {
                cancelOrder.wrap(buffer, body, block, version);
                correlate(cancelOrder.correlationId());
                cancel.orderId = cancelOrder.orderId();
                cancel.memberId = cancelOrder.memberId();
                if (cancel.orderId <= 0 || cancel.memberId <= 0) throw new IllegalArgumentException();
                yield cancel;
            }
            case QueryStatusDecoder.TEMPLATE_ID -> {
                queryStatusDecoder.wrap(buffer, body, block, version);
                correlate(queryStatusDecoder.correlationId());
                yield STATUS;
            }
            case SnapshotConfigDecoder.TEMPLATE_ID -> {
                config.wrap(buffer, body, block, version);
                correlate(config.correlationId());
                configure.seconds = checkedSeconds(config.seconds());
                yield configure;
            }
            case TakeSnapshotDecoder.TEMPLATE_ID -> {
                takeSnapshotDecoder.wrap(buffer, body, block, version);
                correlate(takeSnapshotDecoder.correlationId());
                yield SNAPSHOT;
            }
            case LegacyCommandDecoder.TEMPLATE_ID -> decodeLegacy(legacy.wrap(buffer, body, block, version));
            default -> throw new IllegalArgumentException("Not a session command");
        };
    }

    // 历史录制中的模板 10 与当前指令共享执行策略，避免恢复时出现另一套业务语义。
    private Strategy decodeLegacy(LegacyCommandDecoder command) {
        correlate(command.correlationId());
        int seconds = checkedSeconds(command.seconds());
        return switch (command.action()) {
            case PLACE -> {
                place.order = Order.from(command);
                place.seconds = seconds;
                yield place;
            }
            case CONFIGURE -> {
                configure.seconds = seconds;
                yield configure;
            }
            case STATUS -> STATUS;
            case SNAPSHOT -> SNAPSHOT;
            default -> throw new IllegalArgumentException("Unknown legacy action");
        };
    }

    private void correlate(long id) {
        correlationId = id;
        if (id <= 0) throw new IllegalArgumentException("Invalid correlation ID");
    }

    private static int checkedSeconds(int seconds) {
        if (!SnapshotInterval.isConfigurable(seconds)) throw new IllegalArgumentException("Invalid snapshot interval");
        return seconds;
    }
}
