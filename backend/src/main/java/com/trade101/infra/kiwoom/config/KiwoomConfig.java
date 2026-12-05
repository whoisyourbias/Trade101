package com.trade101.infra.kiwoom.config;

import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KiwoomProperties.class)
public class KiwoomConfig {

    private final KiwoomProperties properties;

    public KiwoomConfig(KiwoomProperties properties) {
        this.properties = properties;
    }

    @Bean
    public RestClient kiwoomRestClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(factory).build();
    }

    @Bean
    public KiwoomCredentialProvider kiwoomCredentialProvider() {
        return new EnvironmentKiwoomCredentialProvider(properties);
    }
}
