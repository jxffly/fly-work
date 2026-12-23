package com.example.aeron.spring.autoconfigure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import java.nio.file.Path;

@ConfigurationProperties("trading.node")
public record NodeSettings(Integer id, @DefaultValue("state") Path directory,
                           @DefaultValue("2") int syncLevel, @DefaultValue("16m") String termLength) {
    public NodeSettings {
        if (id == null || id < 0 || syncLevel < 0 || syncLevel > 2)
            throw new IllegalArgumentException("Set trading.node.id and sync-level (0..2)");
    }
    public Path home() { return directory.toAbsolutePath().normalize().resolve("member-" + id); }
}
