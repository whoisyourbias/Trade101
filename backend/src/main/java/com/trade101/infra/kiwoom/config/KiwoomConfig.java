package com.trade101.infra.kiwoom.config;

import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
        return RestClient.builder().baseUrl(properties.getBaseUrl()).build();
    }

    @Bean
    public KiwoomCredentialProvider kiwoomCredentialProvider() {
        return new EnvironmentKiwoomCredentialProvider(properties);
    }
}
