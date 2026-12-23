package com.zhuxing.cskb.boot.http;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class BoundedRequest extends HttpServletRequestWrapper {
    private final int limit;
    private ServletInputStream stream;

    BoundedRequest(HttpServletRequest request, int limit) {
        super(request);
        this.limit = limit;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (stream != null) return stream;
        ServletInputStream original = super.getInputStream();
        stream =
                new ServletInputStream() {
                    private long read;

                    private int counted(int count) {
                        if (count > 0 && (read += count) > limit) throw new BodyLimitExceeded();
                        return count;
                    }

                    public int read() throws IOException {
                        int value = original.read();
                        if (value >= 0) counted(1);
                        return value;
                    }

                    public int read(byte[] bytes, int offset, int length) throws IOException {
                        return counted(
                                original.read(
                                        bytes, offset, (int) Math.min(length, limit - read + 1)));
                    }

                    public boolean isFinished() {
                        return original.isFinished();
                    }

                    public boolean isReady() {
                        return original.isReady();
                    }

                    public void setReadListener(ReadListener listener) {
                        original.setReadListener(listener);
                    }
                };
        return stream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }
}
