package com.example.aeron.spring.autoconfigure.node;

import com.example.aeron.spring.autoconfigure.config.NodeSettings;
import com.example.aeron.spring.autoconfigure.config.Topology;
import com.example.aeron.spring.common.base.BaseErrorCode;
import com.example.aeron.spring.common.constants.LogConst;
import io.aeron.archive.ArchiveThreadingMode;
import io.aeron.cluster.ClusteredMediaDriver;
import io.aeron.cluster.service.ClusteredService;
import io.aeron.cluster.service.ClusteredServiceContainer;
import io.aeron.driver.ThreadingMode;
import io.aeron.samples.cluster.ClusterConfig;
import lombok.extern.slf4j.Slf4j;
import org.agrona.concurrent.status.CountersReader;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.function.BiFunction;

@Slf4j(topic = LogConst.SERVER_LOG)
public final class MemberRuntime implements AutoCloseable, ApplicationContextAware {
    private final Topology topology;
    private final NodeSettings settings;
    private final ClusteredService service;
    private ConfigurableApplicationContext context;
    private FileChannel lock;
    private @Nullable ClusteredMediaDriver media;
    private ClusteredServiceContainer container;
    private volatile boolean stopping;

    public MemberRuntime(Topology topology, NodeSettings settings, ClusteredService service) {
        this.topology = topology;
        this.settings = settings;
        this.service = service;
    }

    public void setApplicationContext(ApplicationContext ctx) {
        context = (ConfigurableApplicationContext) ctx;
    }

    public void start() throws Exception {
        if (settings.id() >= topology.hosts().size()) throw new IllegalArgumentException("Unknown member ID");
        Path home = Files.createDirectories(settings.home());
        lock = FileChannel.open(home.resolve("member.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (lock.tryLock() == null) throw new IllegalStateException("Already running: " + home);
            String driver = home.resolve("media").toString();
            var config = ClusterConfig.create(settings.id(), topology.hosts(), topology.basePort(), service);
            config.baseDir(home.toFile());
            config.aeronDirectoryName(driver);
            config.errorHandler(e -> log.error("Aeron member error", e));
            config.mediaDriverContext().threadingMode(ThreadingMode.SHARED).dirDeleteOnShutdown(true);
            config.archiveContext().threadingMode(ArchiveThreadingMode.SHARED).deleteArchiveOnStart(false)
                .fileSyncLevel(settings.syncLevel()).catalogFileSyncLevel(settings.syncLevel());
            var consensus = config.consensusModuleContext().fileSyncLevel(settings.syncLevel())
                .ingressChannel("aeron:udp").logChannel("aeron:udp?term-length=" + settings.termLength())
                .terminationHook(this::terminated);
            consensus.archiveContext().aeronDirectoryName(driver);
            var services = config.clusteredServiceContext().terminationHook(this::terminated);
            services.archiveContext().aeronDirectoryName(driver);
            media = ClusteredMediaDriver.launch(config.mediaDriverContext(), config.archiveContext(), consensus);
            container = ClusteredServiceContainer.launch(services);
            log.info("Member {} started at {}", settings.id(), home);
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    /** 与 close 互斥，防止读取期间 CnC 映射被释放。调用方只返回采样值，不保留 reader。 */
    public synchronized <T> T readCounters(BiFunction<CountersReader, Integer, T> query) {
        var driver = media;
        if (driver == null || stopping) throw BaseErrorCode.SERVICE_UNAVAILABLE.exception();
        var context = driver.consensusModule().context();
        return query.apply(context.aeron().countersReader(), context.clusterId());
    }

    private void terminated() {
        if (!stopping) {
            log.error("Cluster agent terminated, stopping member {}", settings.id());
            Thread.ofPlatform().start(context::close);
        }
    }

    public synchronized void close() throws IOException {
        stopping = true;
        try (var _ = lock; var _ = media; var _ = container) {
            log.info("Stopping member {}", settings.id());
        }
    }
}
