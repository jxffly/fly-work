package com.example.aeron.spring.autoconfigure.framework;

import com.example.aeron.spring.autoconfigure.framework.LogFields.Detail;
import com.example.aeron.spring.common.constants.LogConst;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static com.example.aeron.spring.autoconfigure.framework.LogFields.escape;

import static java.nio.charset.StandardCharsets.UTF_8;

/** 统一 HTTP 日志模板，按路径控制请求详情和响应详情。 */
@Slf4j(topic = LogConst.ACCESS_LOG)
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@EnableConfigurationProperties(AccessLogFilter.Settings.class)
public final class AccessLogFilter extends OncePerRequestFilter {
    // method | path | http | code | elapsedUs | reqTruncated | rspTruncated | req | rsp | requestParam | requestParamTruncated | requestBodyLength | requestParamLength | rspBodyLength
    private static final String TEMPLATE = "{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}";
    private final Settings settings;

    @ConfigurationProperties("trading.access-log")
    public record Settings(boolean requestEnabled, @DefaultValue Set<String> requestAllowlist,
                           @DefaultValue("2048") int requestMaxBytes,
                           boolean responseEnabled, @DefaultValue Set<String> responseAllowlist,
                           @DefaultValue("2048") int responseMaxBytes, @DefaultValue("REMOVE") MaskMode maskMode) {
        public Settings {
            if (requestMaxBytes <= 0 || responseMaxBytes <= 0)
                throw new IllegalArgumentException("Access log byte limits must be positive");
        }
    }

    public AccessLogFilter(Settings settings) {
        this.settings = settings;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !log.isInfoEnabled();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        long startNanos = System.nanoTime();
        String path = request.getRequestURI();
        boolean enableLogReq = settings.requestEnabled() && settings.requestAllowlist().contains(path);
        boolean enableLogRsp = settings.responseEnabled() && settings.responseAllowlist().contains(path);
        LogRequest wrappedRequest = enableLogReq
                && JsonLogBody.isUncompressedJson(request.getContentType(), request.getHeader("Content-Encoding"))
                ? new LogRequest(request, settings.requestMaxBytes()) : null;
        LogResponse wrappedResponse = new LogResponse(response, enableLogRsp ? settings.responseMaxBytes() : 0);
        try {
            chain.doFilter(wrappedRequest == null ? request : wrappedRequest, wrappedResponse);
        } finally {
            try {
                long elapsedUs = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos);
                Detail requestBody = wrappedRequest == null ? Detail.DISABLED : wrappedRequest.bodyCapture.finish(settings.maskMode());
                Detail requestParams = enableLogReq
                        ? formatQueryParams(request.getQueryString(), settings.requestMaxBytes(), settings.maskMode()) : Detail.DISABLED;
                Detail responseBody = JsonLogBody.isUncompressedJson(
                        wrappedResponse.getContentType(), wrappedResponse.getHeader("Content-Encoding"))
                        ? wrappedResponse.bodyCapture.finish(settings.maskMode()) : Detail.DISABLED;
                log.info(TEMPLATE, escape(request.getMethod()), escape(path), wrappedResponse.getStatus(),
                        wrappedResponse.bodyCapture.businessCode(),
                        elapsedUs, requestBody.truncated(), responseBody.truncated(),
                        requestBody.text(), responseBody.text(), requestParams.text(),
                        requestParams.truncated(),
                        requestBody.rawBytes(), requestParams.rawBytes(), responseBody.rawBytes());
            } catch (RuntimeException e) {
                LogConst.serverLog.error("Access log failed", e);
            }
        }
    }

    static Detail formatQueryParams(String rawQuery, int maxBytes, MaskMode maskMode) {
        if (rawQuery == null || rawQuery.isEmpty()) return Detail.EMPTY;
        int rawBytes = rawQuery.getBytes(UTF_8).length;
        var queryFields = new LogFields(maxBytes);
        try {
            // 只记录 URL 查询串，避免混入 getParameterMap() 中的表单字段。
            int cursor = 0;
            while (cursor < rawQuery.length()) {
                int start = cursor;
                int end = rawQuery.indexOf('&', start);
                if (end < 0) end = rawQuery.length();
                cursor = end + 1;

                int separator = rawQuery.indexOf('=', start, end);
                int keyEnd = separator < 0 ? end : separator;
                if (keyEnd == start) continue;

                String key = URLDecoder.decode(rawQuery.substring(start, keyEnd), UTF_8);
                String value = separator < 0 ? "" : URLDecoder.decode(rawQuery.substring(separator + 1, end), UTF_8);
                queryFields.add(key, JsonLogBody.isSensitiveKey(key) ? maskMode.maskValue(value) : value);
            }
            return queryFields.finish(rawBytes);
        } catch (IllegalArgumentException _) {
            return new Detail("-", rawBytes, false);
        }
    }
}
