package com.example.aeron.spring.protocol.model;

import com.example.aeron.spring.wire.*;

public record Order(long orderId, long memberId, long symbolId, long price, long quantity,
                    long timestamp, Side side, OrderType orderType, TimeInForce timeInForce) {
    public Order {
        if (orderId <= 0 || memberId <= 0 || symbolId <= 0 || quantity <= 0 || timestamp <= 0 ||
            side == null || side == Side.NULL_VAL || orderType == null || orderType == OrderType.NULL_VAL ||
            timeInForce == null || timeInForce == TimeInForce.NULL_VAL ||
            !validPrice(orderType, price))
            throw new IllegalArgumentException("Invalid order");
    }

    public static boolean validPrice(OrderType type, long price) {
        return type == OrderType.LIMIT ? price > 0 : type == OrderType.MARKET && price == 0;
    }

    public static Order from(NewOrderDecoder d) {
        return new Order(d.orderId(), d.memberId(), d.symbolId(), d.price(), d.quantity(),
            d.timestamp(), d.side(), d.orderType(), d.timeInForce());
    }

    public static Order from(LegacyCommandDecoder d) {
        return new Order(d.orderId(), d.memberId(), d.symbolId(), d.price(), d.quantity(),
            d.timestamp(), d.side(), d.orderType(), d.timeInForce());
    }
}
