package com.sakhtyar.airuntime.transport;

import com.sakhtyar.airuntime.api.ChatFailure;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.http.client.*;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/** LC4J 1.24.1 HTTP SPI isolated here. Streaming is explicitly unavailable on this synchronous transport. */
public final class PinnedChatHttpBuilder implements HttpClientBuilder {
    private final URI target; private final Duration hardTimeout; private final Runnable admission;
    private Duration connect; private Duration read;
    public PinnedChatHttpBuilder(URI target, Duration hardTimeout, Runnable admission) {
        this.target = Objects.requireNonNull(target); this.hardTimeout = Objects.requireNonNull(hardTimeout);
        this.admission = Objects.requireNonNull(admission); this.connect = hardTimeout; this.read = hardTimeout;
    }
    @Override public Duration connectTimeout() { return connect; }
    @Override public Duration readTimeout() { return read; }
    @Override public HttpClientBuilder connectTimeout(Duration v) { connect = bounded(v); return this; }
    @Override public HttpClientBuilder readTimeout(Duration v) { read = bounded(v); return this; }
    private Duration bounded(Duration v) { return v == null || v.isZero() || v.isNegative() || v.compareTo(hardTimeout)>0 ? hardTimeout : v; }
    @Override public HttpClient build() {
        Duration limit = connect.compareTo(read)<0 ? connect : read;
        PinnedHttpTransport transport = new PinnedHttpTransport(target, limit);
        return new HttpClient() {
            @Override public SuccessfulHttpResponse execute(HttpRequest request) {
                if (request.method() != HttpMethod.POST || !request.formDataFields().isEmpty() || !request.formDataFiles().isEmpty())
                    throw new ChatFailure(ChatFailure.Code.POLICY_DENIED);
                PinnedHttpTransport.Response response;
                try { response = transport.exchange(URI.create(request.url()), "POST", request.headers(), request.body(), admission); }
                catch (ChatFailure ex) {
                    if (ex.code() == ChatFailure.Code.TIMEOUT) throw new TimeoutException("AI_TIMEOUT");
                    throw ex;
                }
                if (response.status() < 200 || response.status() > 299) throw new HttpException(response.status(), "AI_HTTP_ERROR");
                return SuccessfulHttpResponse.builder().statusCode(response.status()).headers(response.headers()).body(response.body()).build();
            }
            @Override public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
                throw new UnsupportedOperationException("AI_STREAMING_NOT_ENABLED");
            }
        };
    }
}
