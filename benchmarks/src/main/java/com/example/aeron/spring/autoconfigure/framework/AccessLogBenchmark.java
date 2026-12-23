package com.example.aeron.spring.autoconfigure.framework;

import org.openjdk.jmh.annotations.*;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.json.JsonFactory;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 2, jvmArgsAppend = {"-Xms512m", "-Xmx512m"})
public class AccessLogBenchmark {
    private static final JsonFactory JSON = new JsonFactory();
    private static final String CODE = "{\"code\":";
    private static final byte[] CODE_BYTES = CODE.getBytes(UTF_8);
    private static final int PREFIX_LIMIT = 256;
    private static final String TOKEN = "\"token\":\"";
    private static final String SECRET = "example-secret-123";
    private byte[] body;
    private byte[] asciiBody;
    private String decoded;
    private int tokenStart;
    private int tokenEnd;

    @Param({"1", "10", "100"})
    public int kib;

    @Setup
    public void prepare() {
        String head = CODE + "100400,\"msg\":\"参数错误\",\"orderId\":12345,\"note\":\"";
        String tail = "\"," + TOKEN + SECRET + "\"}";
        int padding = kib * 1024 - (head + tail).getBytes(UTF_8).length;
        String json = head + "a".repeat(padding) + tail;
        body = json.getBytes(UTF_8);
        asciiBody = json.replace("参数错误", "abcdefghijkl").getBytes(UTF_8);
        decoded = new String(body, UTF_8);
        tokenStart = decoded.indexOf(SECRET);
        tokenEnd = tokenStart + SECRET.length();
        String masked = json.replace(SECRET, "******");
        if (body.length != kib * 1024 || asciiBody.length != body.length ||
                !"100400".equals(partCodeDecoded()) || partTokenIndex() + TOKEN.length() != tokenStart ||
                !masked.equals(partRebuild()) || !"100400".equals(codeStringFull()) ||
                !"100400".equals(codeBytes()) || !"100400".equals(codeStringPrefix()) || !"100400".equals(codeJackson()) ||
                !masked.equals(maskString()) || !masked.equals(maskJackson())) {
            throw new IllegalStateException("Benchmark outputs differ");
        }
        var detail = (LogFields.Detail) response2048();
        if (detail.rawBytes() != body.length || detail.truncated() != (body.length > 2048) ||
                !detail.text().equals(body.length > 2048 ? "-" : masked)) {
            throw new IllegalStateException("Unexpected log detail");
        }
    }

    // 拆开测量。查找复用已解码的正文，重建复用已知的敏感值边界。
    @Benchmark
    public String partDecode() {
        return new String(body, UTF_8);
    }

    @Benchmark
    public String partDecodeAscii() {
        return new String(asciiBody, UTF_8);
    }

    @Benchmark
    public String partCodeDecoded() {
        return firstCode(decoded);
    }

    @Benchmark
    public int partTokenIndex() {
        return decoded.indexOf(TOKEN);
    }

    @Benchmark
    public String partRebuild() {
        return decoded.substring(0, tokenStart) + "******" + decoded.substring(tokenEnd);
    }

    // 仅用于固定格式样本，code 在首位，紧跟逗号。
    private static String firstCode(String json) {
        if (!json.startsWith(CODE)) return "-";
        int end = json.indexOf(',', CODE.length());
        return end < 0 ? "-" : json.substring(CODE.length(), end);
    }

    @Benchmark
    public String codeStringFull() {
        return firstCode(new String(body, UTF_8));
    }

    // 只处理固定首字段、无空白且后接逗号的整数。仅解码匹配到的数字区间。
    @Benchmark
    public String codeBytes() {
        int limit = Math.min(PREFIX_LIMIT, body.length);
        int start = CODE_BYTES.length;
        if (limit <= start || !Arrays.equals(body, 0, start, CODE_BYTES, 0, start)) return "-";
        int digits = body[start] == '-' ? start + 1 : start;
        int end = digits;
        while (end < limit && body[end] >= '0' && body[end] <= '9') end++;
        if (end == digits || end == limit || body[end] != ',') return "-";
        return new String(body, start, end - start, UTF_8);
    }

    @Benchmark
    public String codeStringPrefix() {
        return firstCode(new String(body, 0, Math.min(PREFIX_LIMIT, body.length), UTF_8));
    }

    @Benchmark
    public String codeJackson() {
        try (var parser = JSON.createParser(ObjectReadContext.empty(), body, 0, Math.min(PREFIX_LIMIT, body.length))) {
            if (parser.nextToken() == JsonToken.START_OBJECT && "code".equals(parser.nextName())
                    && parser.nextToken() == JsonToken.VALUE_NUMBER_INT) return parser.getString();
            return "-";
        }
    }

    // 两种脱敏均从 UTF-8 字节生成相同的字符串，样本仅含一个无转义的 token。
    @Benchmark
    public String maskString() {
        String json = new String(body, UTF_8);
        int key = json.indexOf(TOKEN);
        if (key < 0) return "-";
        int start = key + TOKEN.length();
        int end = json.indexOf('"', start);
        if (end < 0) return "-";
        return json.substring(0, start) + "******" + json.substring(end);
    }

    @Benchmark
    public String maskJackson() {
        try (var parser = JSON.createParser(ObjectReadContext.empty(), body, 0, body.length)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.PROPERTY_NAME || !"token".equals(parser.currentName())) continue;
                if (parser.nextToken() != JsonToken.VALUE_STRING) return "-";
                int start = Math.toIntExact(parser.currentTokenLocation().getByteOffset());
                parser.finishToken();
                int end = Math.toIntExact(parser.currentLocation().getByteOffset());
                return new String(body, 0, start, UTF_8) + "\"******\"" + new String(body, end, body.length - end, UTF_8);
            }
            return "-";
        }
    }

    // 单独测量现有响应采集，包括复制、长度、业务码提取、限长和符合条件的脱敏。
    @Benchmark
    public Object response2048() {
        var capture = new JsonLogBody(2048, true);
        capture.write(body, 0, body.length);
        return capture.finish(MaskMode.REMOVE);
    }
}
