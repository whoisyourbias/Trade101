package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.infra.gms.client.GmsTextClient;
import com.trade101.infra.gms.config.GmsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class Trade101ApplicationTests {

    @Autowired
    ApplicationContext applicationContext;

    @Test
    @DisplayName("테스트 DB와 가짜 키가 설정되면 애플리케이션 컨텍스트가 로드된다")
    void loadContext_registersApplication_testDatabaseAndCredentialsConfigured() {
        // given
        // 테스트 DB와 가짜 키는 클래스의 SpringBootTest 설정으로 제공한다.

        // when
        Trade101Application application = applicationContext.getBean(Trade101Application.class);

        // then
        assertThat(application).isNotNull();
    }

    @Test
    @DisplayName("GMS 키가 없어도 애플리케이션이 기동하고 GMS 클라이언트를 주입받을 수 있다")
    void loadContext_registersGmsClient_gmsApiKeyMissing() {
        // given
        GmsProperties gmsProperties = applicationContext.getBean(GmsProperties.class);

        // when
        GmsTextClient client = applicationContext.getBean(GmsTextClient.class);

        // then
        assertThat(gmsProperties.isConfigured()).isFalse();
        assertThat(client).isNotNull();
    }

}
