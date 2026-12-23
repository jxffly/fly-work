package com.example.aeron.spring.autoconfigure.framework;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.UnexpectedEndOfInputException;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.io.JsonStringEncoder;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

import static com.example.aeron.spring.common.constants.LogConst.serverLog;
import static java.nio.charset.StandardCharsets.UTF_8;

/** 只保留有界的 UTF-8 JSON 前缀。超限后仍累计原始字节数。 */
final class JsonLogBody {
    private static final JsonFactory JSON = new JsonFactory();
    private static final int CODE_PREFIX_BYTES = 256;
    // JSON 和查询串共用完整字段名。新增敏感字段时显式登记，避免误匹配 tokenCount 等字段。
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "token", "password", "passwd", "secret", "authorization", "cookie",
            "signature", "sign", "phone", "mobile", "email",
            "apikey", "api_key", "api-key", "sessionid", "session_id", "session-id",
            "admintoken", "admin_token", "admin-token", "ordertoken", "order_token", "order-token",
            "accesstoken", "access_token", "access-token", "refreshtoken", "refresh_token", "refresh-token");

    private final boolean isResponse;
    private final int maxBytes;
    private final int captureLimitBytes;
    private byte[] prefixBuffer = new byte[0];
    private int capturedBytes;
    private long rawBytes;
    private String businessCode = "-";

    JsonLogBody(int maxBytes, boolean isResponse) {
        this.isResponse = isResponse;
        this.maxBytes = maxBytes;
        captureLimitBytes = isResponse ? Math.max(CODE_PREFIX_BYTES, maxBytes) : maxBytes;
    }

    static boolean isSensitiveKey(String name) {
        return SENSITIVE_KEYS.contains(name.toLowerCase(Locale.ROOT));
    }

    static boolean isUncompressedJson(String contentType, String contentEncoding) {
        if (contentType == null || contentEncoding != null && !"identity".equalsIgnoreCase(contentEncoding)) return false;
        String type = contentType.toLowerCase(Locale.ROOT);
        int end = type.indexOf(';');
        String mime = end < 0 ? type : type.substring(0, end).trim();
        return mime.equals("application/json") || mime.endsWith("+json");
    }

    void write(byte[] data, int offset, int count) {
        rawBytes += count;
        if (capturedBytes == captureLimitBytes) return;
        int bytesToCopy = Math.min(count, captureLimitBytes - capturedBytes);
        int requiredBytes = capturedBytes + bytesToCopy;
        if (requiredBytes > prefixBuffer.length) {
            int capacity = Math.clamp(2L * prefixBuffer.length, requiredBytes, captureLimitBytes);
            prefixBuffer = Arrays.copyOf(prefixBuffer, capacity);
        }
        if (bytesToCopy > 0) System.arraycopy(data, offset, prefixBuffer, capturedBytes, bytesToCopy);
        capturedBytes = requiredBytes;
    }

    void reset() {
        capturedBytes = 0;
        rawBytes = 0;
        businessCode = "-";
    }

    String businessCode() { return businessCode; }

    /** 请求超限后只保留长度。响应即使不输出正文，也要从已缓存的前缀中尝试读取业务码。 */
    LogFields.Detail finish(MaskMode maskMode) {
        boolean truncated = maxBytes > 0 && rawBytes > maxBytes;
        boolean includeBody = maxBytes > 0 && !truncated;
        String text = null;
        if (capturedBytes > 0 && (isResponse || includeBody)) {
            try (var parser = JSON.createParser(ObjectReadContext.empty(), prefixBuffer, 0, capturedBytes)) {
                text = parseBody(parser, maskMode, includeBody);
            } catch (JacksonException e) {
                logParseFailure(e);
            }
        }
        if (maxBytes == 0) return LogFields.Detail.DISABLED;
        if (text == null) return new LogFields.Detail("-", rawBytes, truncated);

        // 脱敏和转义可能使正文变长，输出限长与原始字节统计相互独立。
        var result = new LogFields(maxBytes);
        result.append(text);
        return result.finish(rawBytes);
    }

    private String parseBody(JsonParser parser, MaskMode mode, boolean includeBody) {
        JsonToken root = parser.nextToken();
        if (root == null || !root.isStructStart()) return null;
        if (isResponse && root == JsonToken.START_OBJECT) {
            businessCode = readBusinessCode(parser, includeBody);
            if (includeBody) positionAtData(parser);
        }
        return includeBody ? readJson(parser, mode) : null;
    }

    /** 标准响应的首字段是 code。读完后保留当前游标，后续脱敏继续使用同一个解析器。 */
    private String readBusinessCode(JsonParser parser, boolean includeBody) {
        String first = parser.nextName();
        if (first == null) return "-";
        if ("code".equals(first)) {
            return parser.nextToken() == JsonToken.VALUE_NUMBER_INT ? parser.getString() : "-";
        }
        // 字段乱序时不能跳过待脱敏的 data。仅在需要正文时用独立游标查找后置的 code。
        if (!includeBody) return findCode(parser);
        try (var lookup = JSON.createParser(ObjectReadContext.empty(), prefixBuffer, 0, capturedBytes)) {
            lookup.nextToken();
            lookup.nextName();
            return findCode(lookup);
        }
    }

    private static String findCode(JsonParser parser) {
        for (String name = parser.currentName(); name != null; name = parser.nextName()) {
            JsonToken value = parser.nextToken();
            if ("code".equals(name) && value == JsonToken.VALUE_NUMBER_INT) return parser.getString();
            parser.skipChildren();
        }
        return "-";
    }

    /** 仅跳过标准响应的元数据。遇到未知字段保留当前位置，防止漏掉敏感值。 */
    private static void positionAtData(JsonParser parser) {
        if (parser.currentToken().isScalarValue()) parser.nextToken();
        if (parser.currentToken() != JsonToken.PROPERTY_NAME) return;
        if ("msg".equals(parser.currentName())) {
            if (!parser.nextToken().isScalarValue()) return;
            parser.nextToken();
        }
        if (parser.currentToken() == JsonToken.PROPERTY_NAME && "data".equals(parser.currentName())) {
            parser.nextToken();
        }
    }

    /** 请求从根节点、标准响应从 data 开始。按原始字节偏移替换，保留响应外层和原有格式。 */
    private String readJson(JsonParser parser, MaskMode mode) {
        StringBuilder masked = null;
        int copiedUntil = 0;
        while (!parser.streamReadContext().inRoot()) {
            if (parser.currentToken() == JsonToken.PROPERTY_NAME && isSensitiveKey(parser.currentName())) {
                if (masked == null) masked = new StringBuilder();
                copiedUntil = appendMaskedValue(parser, mode, masked, copiedUntil);
            }
            if (parser.nextToken() == null) return null;
        }
        if (parser.nextToken() != null) return null;
        if (masked == null) return new String(prefixBuffer, 0, capturedBytes, UTF_8);
        return masked.append(new String(prefixBuffer, copiedUntil, capturedBytes - copiedUntil, UTF_8)).toString();
    }

    /** 保留敏感值之前的原始 JSON，返回被替换值之后的字节偏移。 */
    private int appendMaskedValue(JsonParser parser, MaskMode mode, StringBuilder masked, int copiedUntil) {
        JsonToken value = parser.nextToken();
        int start = Math.toIntExact(parser.currentTokenLocation().getByteOffset());
        String replacement = MaskMode.MASK;
        if (mode == MaskMode.PARTIAL && (value == JsonToken.VALUE_STRING || value.isNumeric())) {
            replacement = mode.maskValue(parser.getString());
        }
        // 对象和数组整体遮盖。字符串可能延迟解析，必须读完才能取得准确的结束位置。
        parser.skipChildren();
        parser.finishToken();
        masked.append(new String(prefixBuffer, copiedUntil, start - copiedUntil, UTF_8)).append('"');
        JsonStringEncoder.getInstance().quoteAsString(replacement, masked);
        masked.append('"');
        return Math.toIntExact(parser.currentLocation().getByteOffset());
    }

    private void logParseFailure(JacksonException error) {
        // 仅缓存前缀导致的提前结束是正常情况，其余解析异常保留原始消息和堆栈。
        if (capturedBytes < rawBytes && error instanceof UnexpectedEndOfInputException) return;
        var location = error.getLocation();
        serverLog.error("Access JSON parse failed direction={} error={} offset={} capturedBytes={} rawBytes={}",
                isResponse ? "response" : "request", error.getClass().getSimpleName(),
                location == null ? -1 : location.getByteOffset(), capturedBytes, rawBytes, error);
    }
}
