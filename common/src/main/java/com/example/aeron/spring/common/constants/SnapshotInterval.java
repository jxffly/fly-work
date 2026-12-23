package com.example.aeron.spring.common.constants;

/** 集群快照间隔的协议边界，单位为秒。 */
public final class SnapshotInterval {
    private SnapshotInterval() {}

    /** 仅供集群内部初始化和恢复使用，不能作为配置提交。 */
    public static final int UNINITIALIZED = -1;
    public static final int DISABLED = 0;
    public static final int MAX_SECONDS = 86_400;

    public static boolean isConfigurable(int seconds) {
        return seconds >= DISABLED && seconds <= MAX_SECONDS;
    }
}
