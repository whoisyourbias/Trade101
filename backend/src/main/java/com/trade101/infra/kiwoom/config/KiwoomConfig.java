package com.trade101.infra.kiwoom.config;

import com.trade101.infra.kiwoom.client.DeadlineAwareKiwoomRequestFactory;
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
        return createClient(properties.getBaseUrl());
    }

    @Bean
    public RestClient kiwoomMemberMockRestClient() {
        return createClient("https://mockapi.kiwoom.com");
    }

    private RestClient createClient(String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(new DeadlineAwareKiwoomRequestFactory(factory))
                .requestInterceptor((request, body, execution) -> {
                    // 모의투자에서 청크로 보낸 POST는 응답 본문 종료가 지연될 수 있다.
                    request.getHeaders().setContentLength(body.length);
                    return execution.execute(request, body);
                })
                .build();
    }

}
