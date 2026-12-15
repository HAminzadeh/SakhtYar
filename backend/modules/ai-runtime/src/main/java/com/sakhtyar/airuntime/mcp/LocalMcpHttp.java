package com.sakhtyar.airuntime.mcp;

import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Numeric loopback only, synthetic fixtures only. No DNS, proxy, redirects, SSE or real remote adapter. */
final class LocalMcpHttp implements AutoCloseable {
    private final URI endpoint;
    private final String fixtureToken;
    private final Duration timeout;
    private final HttpClient client;
    private boolean closed;
     LocalMcpHttp(URI configured,URI requested,String fixtureToken,Duration timeout){
        endpoint=McpAdmission.fixtureEndpoint(configured,requested);
        if(fixtureToken==null||!fixtureToken.matches("fixture-[a-f0-9]{64}")||timeout==null||timeout.isNegative()||timeout.isZero()||timeout.toMillis()<1||timeout.compareTo(Duration.ofSeconds(5))>0)throw fail(Code.DENIED);
        this.fixtureToken=fixtureToken;this.timeout=timeout;
        client=HttpClient.newBuilder().proxy(new ProxySelector(){
            @Override public List<Proxy> select(URI uri){return List.of(Proxy.NO_PROXY);}
            @Override public void connectFailed(URI uri,SocketAddress addr,java.io.IOException e){}
        }).followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
    }
    public byte[] post(byte[] request,boolean notification,boolean initialized){
        if(closed)throw fail(Code.DENIED);
        if(Thread.currentThread().isInterrupted())throw fail(Code.CANCELLED);
        if(request==null||request.length==0||request.length>MAX_BYTES)throw fail(Code.OUTPUT_LIMIT);
        CompletableFuture<HttpResponse<byte[]>> future=null;
        try{
            var builder=HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Content-Type","application/json").header("Accept","application/json, text/event-stream")
                .header("Authorization","Bearer "+fixtureToken);
            if(initialized)builder.header("MCP-Protocol-Version",VERSION);
            future=client.sendAsync(builder.POST(HttpRequest.BodyPublishers.ofByteArray(request)).build(),info->new LimitedBody());
            var response=future.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            int status=response.statusCode();
            if(status==401||status==403)throw fail(Code.AUTHENTICATION);
            if(status==429)throw fail(Code.RATE_LIMIT);
            if(status>=300&&status<400)throw fail(Code.DENIED);
            if(response.headers().firstValue("Mcp-Session-Id").isPresent())throw fail(Code.VERSION_MISMATCH);
            if(notification){if(status!=202||response.body().length!=0)throw fail(Code.INVALID_RESPONSE);return new byte[0];}
            if(status!=200)throw fail(Code.TRANSPORT);
            String contentType=response.headers().firstValue("Content-Type").orElse("");
            if(!contentType.split(";",2)[0].strip().equalsIgnoreCase("application/json"))throw fail(Code.INVALID_RESPONSE);
            if(response.headers().firstValue("Content-Encoding").filter(x->!x.equalsIgnoreCase("identity")).isPresent())throw fail(Code.INVALID_RESPONSE);
            return response.body();
        }catch(Failure e){throw e;}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw fail(Code.CANCELLED);}
        catch(TimeoutException e){throw fail(Code.TIMEOUT);}
        catch(ExecutionException e){Throwable cause=e.getCause();if(cause instanceof Failure f)throw f;if(cause instanceof HttpTimeoutException)throw fail(Code.TIMEOUT);throw fail(Code.TRANSPORT);}
        catch(RuntimeException e){throw fail(Code.TRANSPORT);}
        finally{if(future!=null&&!future.isDone())future.cancel(true);}
    }
    @Override public void close(){if(!closed){closed=true;client.shutdownNow();}}
    @Override public String toString(){return "LocalMcpHttp[redacted]";}
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate=HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription sub;private int size;private boolean stopped;
        public CompletionStage<byte[]> getBody(){return delegate.getBody();}
        public void onSubscribe(Flow.Subscription s){sub=s;delegate.onSubscribe(s);}
        public void onNext(List<ByteBuffer> buffers){if(stopped)return;for(var b:buffers){if(b.remaining()>MAX_BYTES-size){stopped=true;sub.cancel();delegate.onError(fail(Code.OUTPUT_LIMIT));return;}size+=b.remaining();}delegate.onNext(buffers);}
        public void onError(Throwable e){if(!stopped){stopped=true;delegate.onError(e);}}
        public void onComplete(){if(!stopped){stopped=true;delegate.onComplete();}}
    }
}
