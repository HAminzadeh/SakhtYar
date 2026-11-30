package com.sakhtyar.airuntime.transport;

import com.sakhtyar.airuntime.api.ChatFailure;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Single-origin, synchronous, bounded HTTP. No redirects, proxies, cookies or automatic app retries.
 * No request/response content is included in thrown exceptions. Network egress firewall remains mandatory.
 */
public final class PinnedHttpTransport {
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final ProxySelector DIRECT = new ProxySelector() {
        @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
        @Override public void connectFailed(URI uri, SocketAddress address, java.io.IOException ex) { }
    };
    private final URI endpoint;
    private final Duration timeout;
    public PinnedHttpTransport(URI endpoint, Duration timeout) {
        Objects.requireNonNull(endpoint); Objects.requireNonNull(timeout);
        if (endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                || endpoint.getRawQuery() != null || !endpoint.normalize().equals(endpoint)
                || !("https".equals(endpoint.getScheme()) || ("http".equals(endpoint.getScheme())
                    && "127.0.0.1".equals(endpoint.getHost())))
                || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new ChatFailure(ChatFailure.Code.INVALID_REQUEST);
        }
        this.endpoint = endpoint; this.timeout = timeout;
    }
    public Response exchange(URI target, String method, Map<String,List<String>> headers, String body, Runnable admission) {
        if (!endpoint.equals(target) || !("POST".equals(method) || "GET".equals(method))
                || (body != null && body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY))
            throw new ChatFailure(ChatFailure.Code.POLICY_DENIED);
        check(admission);
        HttpClient client = HttpClient.newBuilder().proxy(DIRECT).followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target).timeout(timeout);
            if (headers != null) headers.forEach((name, values) -> values.forEach(v -> builder.header(name, v)));
            builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            check(admission);
            future = client.sendAsync(builder.build(), info -> new BoundedBody());
            HttpResponse<byte[]> response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            check(admission);
            return new Response(response.statusCode(), response.headers().map(), response.body());
        } catch (ChatFailure ex) { throw ex; }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new ChatFailure(ChatFailure.Code.CANCELLED); }
        catch (java.util.concurrent.TimeoutException ex) { throw new ChatFailure(ChatFailure.Code.TIMEOUT); }
        catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof HttpTimeoutException) throw new ChatFailure(ChatFailure.Code.TIMEOUT);
            if (cause instanceof ChatFailure f) throw f;
            throw new ChatFailure(ChatFailure.Code.TRANSPORT_OR_PROVIDER);
        } catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.TRANSPORT_OR_PROVIDER); }
        finally { if (future != null && !future.isDone()) future.cancel(true); client.shutdownNow(); }
    }
    private static void check(Runnable admission) {
        if (Thread.currentThread().isInterrupted()) throw new ChatFailure(ChatFailure.Code.CANCELLED);
        Objects.requireNonNull(admission).run();
    }
    public record Response(int status, Map<String,List<String>> headers, byte[] body) {
        @Override public String toString() { return "Response[status=" + status + ", redacted]"; }
    }
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription; private long count; private boolean stopped;
        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription s) { subscription = s; delegate.onSubscribe(s); }
        @Override public void onNext(List<ByteBuffer> items) {
            if (stopped) return;
            for (ByteBuffer b : items) count += b.remaining();
            if (count > MAX_BODY) {
                stopped = true; subscription.cancel(); delegate.onError(new ChatFailure(ChatFailure.Code.OUTPUT_LIMIT));
            } else delegate.onNext(items);
        }
        @Override public void onError(Throwable ex) { if (!stopped) { stopped = true; delegate.onError(ex); } }
        @Override public void onComplete() { if (!stopped) { stopped = true; delegate.onComplete(); } }
    }
}
