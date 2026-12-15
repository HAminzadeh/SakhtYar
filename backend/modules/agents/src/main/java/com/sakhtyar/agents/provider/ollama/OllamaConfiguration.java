package com.sakhtyar.agents.provider.ollama;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class OllamaConfiguration {

    @Bean
    @Qualifier("ollamaRestClient")
    RestClient ollamaRestClient(OllamaProperties properties) {
        // Preserve application startup even when AI is disabled or misconfigured.
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(java.net.HttpURLConnection connection,String method) throws java.io.IOException {
                java.net.URL endpoint=connection.getURL();
                com.sakhtyar.airuntime.api.RuntimeSafety.requireRunning();
                if (!"GET".equals(method) || !"/api/tags".equals(endpoint.getPath()))
                    throw new java.io.IOException("AI_LEGACY_TRANSPORT_QUARANTINED");
                if (!"http".equals(endpoint.getProtocol()) || !"127.0.0.1".equals(endpoint.getHost())
                        || endpoint.getPort()<1 || endpoint.getPort()>65535 || endpoint.getUserInfo()!=null
                        || endpoint.getQuery()!=null || endpoint.getRef()!=null)
                    throw new java.io.IOException("AI_LOCAL_ENDPOINT_REQUIRED");
                super.prepareConnection(connection,method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setProxy(java.net.Proxy.NO_PROXY);
        Duration timeout = Duration.ofSeconds(Math.max(5, properties.getTimeoutSeconds()));
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);

        return RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .defaultHeader("Accept", "application/json")
                .defaultHeader("Content-Type", "application/json")
                .build();
    }
}
