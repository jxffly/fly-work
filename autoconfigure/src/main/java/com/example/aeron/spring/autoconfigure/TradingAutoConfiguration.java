package com.example.aeron.spring.autoconfigure;

import com.example.aeron.spring.autoconfigure.client.TradingClient;
import com.example.aeron.spring.autoconfigure.node.MemberRuntime;
import com.example.aeron.spring.autoconfigure.config.Topology;
import com.example.aeron.spring.autoconfigure.config.ClientSettings;
import com.example.aeron.spring.autoconfigure.config.NodeSettings;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;

@AutoConfiguration
@ConditionalOnClass(io.aeron.cluster.client.AeronCluster.class)
public class TradingAutoConfiguration {
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "trading.client", name = "enabled", havingValue = "true")
    @EnableConfigurationProperties({Topology.class, ClientSettings.class})
    static class Client {
        @Bean(initMethod = "start", destroyMethod = "close")
        @ConditionalOnMissingBean
        TradingClient tradingClient(Topology topology, ClientSettings settings) {
            return new TradingClient(topology, settings);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "trading.node", name = "enabled", havingValue = "true")
    @EnableConfigurationProperties({Topology.class, NodeSettings.class})
    static class Node {
        @Bean(initMethod = "start", destroyMethod = "close")
        @ConditionalOnMissingBean
        MemberRuntime memberRuntime(Topology topology, NodeSettings settings,
                                    io.aeron.cluster.service.ClusteredService service) {
            return new MemberRuntime(topology, settings, service);
        }
    }
}
