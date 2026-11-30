package com.sakhtyar.airuntime.transport;
import com.sakhtyar.airuntime.api.ChatFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class PinnedTransportContractTest {
    private HttpServer stub; private URI uri; private AtomicInteger calls; private AtomicInteger diverted;
    @BeforeEach void start() throws Exception {
        calls=new AtomicInteger(); diverted=new AtomicInteger();
        stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        uri=URI.create("http://127.0.0.1:"+stub.getAddress().getPort()+"/chat");
        stub.createContext("/chat",ex->{ try(ex){ calls.incrementAndGet();
            byte[] data="ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getRequestBody().readAllBytes(); ex.sendResponseHeaders(200,data.length); ex.getResponseBody().write(data); }});
        stub.createContext("/redirect",ex->{ try(ex){ex.getResponseHeaders().set("Location",uri.resolve("/diverted").toString());ex.sendResponseHeaders(307,-1);} });
        stub.createContext("/diverted",ex->{try(ex){diverted.incrementAndGet();ex.sendResponseHeaders(200,-1);}});
        stub.createContext("/large",ex->{try(ex){byte[] bytes=new byte[2*1024*1024+1];ex.sendResponseHeaders(200,bytes.length);ex.getResponseBody().write(bytes);}});
        stub.start();
    }
    @AfterEach void stop(){if(stub!=null)stub.stop(0);}
    private PinnedHttpTransport transport(URI u){return new PinnedHttpTransport(u,Duration.ofSeconds(3));}
    @Test void allowsExactDestination(){assertEquals(200,transport(uri).exchange(uri,"POST",Map.of(),"synthetic",()->{}).status());assertEquals(1,calls.get());}
    @Test void refusesDifferentPath(){assertThrows(ChatFailure.class,()->transport(uri).exchange(uri.resolve("/diverted"),"POST",Map.of(),"synthetic",()->{}));assertEquals(0,diverted.get());}
    @Test void refusesRedirect(){URI redirect=uri.resolve("/redirect");assertEquals(307,transport(redirect).exchange(redirect,"POST",Map.of(),"synthetic",()->{}).status());assertEquals(0,diverted.get());}
    @Test void refusesUnauthorizedBeforeNetwork(){assertThrows(SecurityException.class,()->transport(uri).exchange(uri,"POST",Map.of(),"synthetic",()->{throw new SecurityException();}));assertEquals(0,calls.get());}
    @Test void boundsResponse(){URI large=uri.resolve("/large");assertThrows(ChatFailure.class,()->transport(large).exchange(large,"GET",Map.of(),null,()->{}));}
    @Test void refusesCleartextNonLoopback(){assertThrows(ChatFailure.class,()->transport(URI.create("http://192.0.2.1/chat")));}
}
