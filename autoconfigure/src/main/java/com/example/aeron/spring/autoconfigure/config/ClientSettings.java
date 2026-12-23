package com.example.aeron.spring.autoconfigure.config;

import com.example.aeron.spring.common.constants.SnapshotInterval;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import java.time.Duration;

@ConfigurationProperties("trading.client")
public record ClientSettings(@DefaultValue("127.0.0.1:0") String egress,
                             @DefaultValue("1024") int queueCapacity,
                             @DefaultValue("128") int maxInFlight,
                             @DefaultValue("5s") Duration requestTimeout,
                             @DefaultValue("3s") Duration connectTimeout,
                             @DefaultValue("500ms") Duration reconnectDelay,
                             @DefaultValue("60") int initialSnapshotSeconds) {
    public ClientSettings {
        if (egress.isBlank() || queueCapacity < 1 || maxInFlight < 1 ||
            requestTimeout.toMillis() < 1 || connectTimeout.toMillis() < 1 ||
            reconnectDelay.toMillis() < 1 || !SnapshotInterval.isConfigurable(initialSnapshotSeconds))
            throw new IllegalArgumentException("Invalid trading.client settings");
    }
}
