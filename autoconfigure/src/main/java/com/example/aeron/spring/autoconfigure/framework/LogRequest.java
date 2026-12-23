package com.example.aeron.spring.autoconfigure.framework;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/** 仅观察应用实际读取的字节，不预读或重放请求。 */
final class LogRequest extends HttpServletRequestWrapper {
    final JsonLogBody bodyCapture;
    private @Nullable ServletInputStream stream;

    LogRequest(HttpServletRequest request, int maxBytes) {
        super(request);
        bodyCapture = new JsonLogBody(maxBytes, false);
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (stream == null) {
            ServletInputStream source = super.getInputStream();
            stream = new ServletInputStream() {
                private final byte[] singleByte = new byte[1];
                @Override public boolean isFinished() { return source.isFinished(); }
                @Override public boolean isReady() { return source.isReady(); }
                @Override public void setReadListener(ReadListener listener) { source.setReadListener(listener); }
                @Override public void close() throws IOException { source.close(); }

                @Override
                public int read() throws IOException {
                    int b = source.read();
                    if (b >= 0) {
                        singleByte[0] = (byte) b;
                        bodyCapture.write(singleByte, 0, 1);
                    }
                    return b;
                }

                @Override
                public int read(byte[] data, int offset, int count) throws IOException {
                    int bytesRead = source.read(data, offset, count);
                    if (bytesRead > 0) bodyCapture.write(data, offset, bytesRead);
                    return bytesRead;
                }
            };
        }
        return stream;
    }
}
