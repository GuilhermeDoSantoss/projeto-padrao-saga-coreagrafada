package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * Bounds the size of every {@code @RequestBody} (A-F6). Without it the JSON reader buffers whatever the client sends,
 * so one request can take the heap. A declared {@code Content-Length} above the limit is refused before reading; a
 * body without one (chunked) is read through a counting stream that stops at the limit. Both end as 413.
 *
 * <p>The legitimate bodies of this API are under 1 KiB; the default of 16 KiB leaves room without letting a
 * single request matter.
 */
@ControllerAdvice
final class RequestBodyLimit extends RequestBodyAdviceAdapter {

    private final long limitBytes;

    RequestBodyLimit(@Value("${saga.http.max-request-body:16KB}") DataSize limit) {
        if (limit.toBytes() < 1) {
            throw new IllegalArgumentException("saga.http.max-request-body must be positive");
        }
        this.limitBytes = limit.toBytes();
    }

    @Override
    public boolean supports(
            MethodParameter methodParameter, Type targetType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        if (inputMessage.getHeaders().getContentLength() > limitBytes) {
            throw new RequestBodyTooLargeException(limitBytes);
        }
        return new HttpInputMessage() {
            @Override
            public InputStream getBody() throws IOException {
                return new LimitedInputStream(inputMessage.getBody(), limitBytes);
            }

            @Override
            public HttpHeaders getHeaders() {
                return inputMessage.getHeaders();
            }
        };
    }

    /**
     * Throws once more than {@code limit} bytes have been read. Unchecked, so the JSON reader lets it through between
     * tokens; inside a field value the reader wraps it, and {@link ApiExceptionHandler} looks for it in the causes.
     */
    static final class LimitedInputStream extends FilterInputStream {

        private final long limit;
        private long count;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count(skipped);
            return skipped;
        }

        private void count(long n) {
            count += n;
            if (count > limit) {
                throw new RequestBodyTooLargeException(limit);
            }
        }
    }
}
