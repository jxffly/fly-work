package com.example.aeron.spring.gateway.model;

import com.example.aeron.spring.protocol.model.Order;
import com.example.aeron.spring.wire.OrderType;
import jakarta.validation.*;
import java.lang.annotation.*;

/** 将订单类型与价格的联合校验结果绑定到 price 字段。 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidOrderPrice.Validator.class)
public @interface ValidOrderPrice {
    String message() default "限价单价格必须大于 0，市价单价格必须等于 0";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<ValidOrderPrice, OrderRequest> {
        @Override
        public boolean isValid(OrderRequest order, ConstraintValidatorContext context) {
            if (order == null || order.price() == null || order.orderType() == null) return true;
            OrderType type = switch (order.orderType()) {
                case "LIMIT" -> OrderType.LIMIT;
                case "MARKET" -> OrderType.MARKET;
                default -> null; // 订单类型错误由字段约束报告。
            };
            if (type == null || Order.validPrice(type, order.price())) return true;
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                .addPropertyNode("price").addConstraintViolation();
            return false;
        }
    }
}
