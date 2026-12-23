package com.example.aeron.spring.common.constants;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 各服务共用固定的 Logger 名称，按实例目录隔离日志文件。 */
public final class LogConst {
    public static final String DATA_LOG = "data";
    public static final String ACCESS_LOG = "access";
    public static final String SERVER_LOG = "server";

    public static final Logger dataLog = LoggerFactory.getLogger(DATA_LOG);
    public static final Logger accessLog = LoggerFactory.getLogger(ACCESS_LOG);
    public static final Logger serverLog = LoggerFactory.getLogger(SERVER_LOG);

    private LogConst() {}
}
