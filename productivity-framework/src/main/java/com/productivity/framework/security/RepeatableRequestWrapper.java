package com.productivity.framework.security;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Bounded repeatable-read {@link HttpServletRequestWrapper} so payload validation can inspect
 * JSON/text request bodies while preserving the stream for downstream Spring MVC controllers.
 */
public final class RepeatableRequestWrapper extends HttpServletRequestWrapper {
    private final byte[] cachedBody;

    private RepeatableRequestWrapper(HttpServletRequest request, byte[] cachedBody) {
        super(request);
        this.cachedBody = cachedBody;
    }

    public static RepeatableRequestWrapper readBounded(HttpServletRequest request, long maxBytes)
            throws IOException, PayloadTooLargeException {
        long contentLength = request.getContentLengthLong();
        if (maxBytes > 0 && contentLength > maxBytes) {
            throw new PayloadTooLargeException("Request payload exceeds limit of " + maxBytes + " bytes");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream in = request.getInputStream()) {
            byte[] chunk = new byte[4096];
            long total = 0;
            int read;
            while ((read = in.read(chunk)) != -1) {
                total += read;
                if (maxBytes > 0 && total > maxBytes) {
                    throw new PayloadTooLargeException("Request payload exceeds limit of " + maxBytes + " bytes");
                }
                buffer.write(chunk, 0, read);
            }
        }
        return new RepeatableRequestWrapper(request, buffer.toByteArray());
    }

    public byte[] getCachedBody() {
        return cachedBody;
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream input = new ByteArrayInputStream(cachedBody);
        return new ServletInputStream() {
            @Override public boolean isFinished() { return input.available() == 0; }
            @Override public boolean isReady() { return true; }
            @Override public void setReadListener(ReadListener readListener) {}
            @Override public int read() { return input.read(); }
        };
    }

    @Override
    public BufferedReader getReader() {
        String enc = getCharacterEncoding();
        Charset charset = enc != null ? Charset.forName(enc) : StandardCharsets.UTF_8;
        return new BufferedReader(new InputStreamReader(getInputStream(), charset));
    }

    public static final class PayloadTooLargeException extends Exception {
        public PayloadTooLargeException(String message) {
            super(message);
        }
    }
}
