package com.trade101.infra.gms.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GmsProperties.class)
public class GmsConfig {

    private static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    public HttpClient gmsHttpClient(GmsProperties properties) {
        return createHttpClient(properties.getRequestTimeout());
    }

    public static HttpClient createHttpClient(Duration requestTimeout) {
        Duration connectTimeout = requestTimeout.compareTo(MAX_CONNECT_TIMEOUT) < 0 ? requestTimeout : MAX_CONNECT_TIMEOUT;
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
    }
}
