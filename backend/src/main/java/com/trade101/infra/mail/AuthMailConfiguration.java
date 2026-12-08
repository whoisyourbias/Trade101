package com.trade101.infra.mail;

import com.trade101.domain.member.gateway.AuthMailGateway;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

@Configuration(proxyBeanMethods = false)
public class AuthMailConfiguration {
    @Bean
    URI authLinkOrigin(Environment environment,
            @Value("${trade101.member.public-url:}") String publicUrl,
            @Value("${trade101.member.mail.transport:}") String transport,
            @Value("${trade101.member.mail.from:}") String sender,
            @Value("${trade101.member.mail.region:}") String region) {
        boolean test = environment.acceptsProfiles(Profiles.of("test"));
        boolean local = environment.acceptsProfiles(Profiles.of("local"));
        if (!test) {
            if (!transport.equals(local ? "smtp" : "ses")) {
                throw new IllegalStateException("Configure the authentication mail transport for this environment");
            }
            validateSender(sender);
            if (!local && !region.matches("[a-z]{2}(?:-[a-z0-9]+)+-[1-9][0-9]*")) {
                throw new IllegalStateException("Configure a valid authentication mail SES region");
            }
        }
        return validateOrigin(test && publicUrl.isBlank() ? "http://localhost:5173" : publicUrl, local || test);
    }

    private URI validateOrigin(String publicUrl, boolean loopbackAllowed) {
        try {
            URI origin = URI.create(publicUrl);
            boolean loopback = loopbackAllowed && "http".equals(origin.getScheme())
                    && "localhost".equalsIgnoreCase(origin.getHost());
            if (origin.getHost() != null && origin.getUserInfo() == null
                    && origin.getRawQuery() == null && origin.getRawFragment() == null
                    && (origin.getPath().isEmpty() || "/".equals(origin.getPath()))
                    && (loopback || "https".equals(origin.getScheme()))) {
                return origin;
            }
        } catch (IllegalArgumentException ignored) {
            // 시작 오류에 구성 원문을 남기지 않는다.
        }
        throw new IllegalStateException("Configure the public HTTPS origin for authentication links");
    }

    private void validateSender(String sender) {
        try {
            InternetAddress address = new InternetAddress(sender, true);
            address.validate();
            if (sender.equals(address.getAddress()) && sender.chars().allMatch(c -> c >= 33 && c < 127)) {
                return;
            }
        } catch (AddressException ignored) {
            // 제공된 발신자 원문은 오류에 포함하지 않는다.
        }
        throw new IllegalStateException("Configure a valid authentication mail sender");
    }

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
