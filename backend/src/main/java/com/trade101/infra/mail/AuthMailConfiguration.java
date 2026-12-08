package com.trade101.infra.mail;

import com.trade101.domain.member.gateway.AuthMailGateway;
import java.time.Duration;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

@Configuration(proxyBeanMethods = false)
public class AuthMailConfiguration {
    @Bean
    @ConditionalOnProperty(name = "trade101.member.mail.transport", havingValue = "smtp")
    AuthMailGateway localAuthMailSender(JavaMailSender sender, @Value("${trade101.member.mail.from}") String from) {
        return new LocalAuthMailSender(sender, from);
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "trade101.member.mail.transport", havingValue = "ses")
    SesV2Client memberSesClient(@Value("${trade101.member.mail.region}") String region) {
        return SesV2Client.builder().region(Region.of(region))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .overrideConfiguration(builder -> builder.apiCallTimeout(Duration.ofSeconds(8))
                        .apiCallAttemptTimeout(Duration.ofSeconds(4)))
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "trade101.member.mail.transport", havingValue = "ses")
    AuthMailGateway sesAuthMailSender(SesV2Client client, @Value("${trade101.member.mail.from}") String from) {
        return new SesAuthMailSender(client, from);
    }

    @Bean
    Executor authMailExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("auth-mail-");
        return executor;
    }
}
