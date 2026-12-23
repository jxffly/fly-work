package com.example.aeron.spring.autoconfigure.framework;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/** 原样写出 MVC 响应，日志不改变响应提交时机。 */
final class LogResponse extends HttpServletResponseWrapper {
    final JsonLogBody bodyCapture;
    private @Nullable ServletOutputStream stream;

    LogResponse(HttpServletResponse response, int maxBytes) {
        super(response);
        bodyCapture = new JsonLogBody(maxBytes, true);
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
        if (stream == null) {
            ServletOutputStream target = super.getOutputStream();
            stream = new ServletOutputStream() {
                private final byte[] singleByte = new byte[1];
                @Override public boolean isReady() { return target.isReady(); }
                @Override public void setWriteListener(WriteListener listener) { target.setWriteListener(listener); }
                @Override public void flush() throws IOException { target.flush(); }
                @Override public void close() throws IOException { target.close(); }

                @Override
                public void write(int value) throws IOException {
                    target.write(value);
                    singleByte[0] = (byte) value;
                    bodyCapture.write(singleByte, 0, 1);
                }

                @Override
                public void write(byte[] data, int offset, int length) throws IOException {
                    target.write(data, offset, length);
                    bodyCapture.write(data, offset, length);
                }
            };
        }
        return stream;
    }

    @Override
    public void resetBuffer() {
        super.resetBuffer();
        bodyCapture.reset();
    }

    @Override
    public void reset() {
        super.reset();
        stream = null;
        bodyCapture.reset();
    }
}
