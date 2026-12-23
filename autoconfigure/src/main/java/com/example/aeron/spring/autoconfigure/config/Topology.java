package com.example.aeron.spring.autoconfigure.config;

import io.aeron.samples.cluster.ClusterConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import java.util.Collections;
import java.util.List;

@ConfigurationProperties("trading.cluster")
public record Topology(List<String> hosts, @DefaultValue("31000") int basePort) {
    private static final List<String> DEFAULT_HOSTS = Collections.nCopies(3, "127.0.0.1");

    public Topology {
        hosts = hosts == null ? DEFAULT_HOSTS : List.copyOf(hosts);
        if (hosts.size() < 3 || hosts.size() % 2 == 0 ||
            hosts.stream().anyMatch(String::isBlank) || basePort < 1024 ||
            basePort + hosts.size() * 100L > 65535)
            throw new IllegalArgumentException("Expected an odd cluster of at least three hosts and valid ports");
    }
    public String endpoints() {
        return ClusterConfig.ingressEndpoints(hosts, basePort, ClusterConfig.CLIENT_FACING_PORT_OFFSET);
    }
}
