package com.trade101.global.sse;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.coyote.ActionCode;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SseTomcatConfiguration {
    private static final String ABORT_ATTRIBUTE = SseTomcatConfiguration.class.getName() + ".abort";

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> sseAbortValve() {
        return factory -> factory.addContextValves(new ValveBase(true) {
            @Override
            public void invoke(Request request, Response response) throws IOException, ServletException {
                String path = request.getServletPath();
                if ("/api/sse/public".equals(path) || "/api/sse/member".equals(path)) {
                    request.setAttribute(ABORT_ATTRIBUTE, new Abort(response.getCoyoteResponse()));
                }
                getNext().invoke(request, response);
            }
        });
    }

    static Abort abortFor(HttpServletRequest request) {
        return (Abort) request.getAttribute(ABORT_ATTRIBUTE);
    }

    static final class Abort {
        private org.apache.coyote.Response response;

        private Abort(org.apache.coyote.Response response) {
            this.response = response;
        }

        synchronized void discardPendingWrites() {
            if (response != null) {
                // complete()는 남은 출력을 비우려 하므로, 기한을 넘긴 요청의 쓰기를 먼저 중단한다.
                response.action(ActionCode.CLOSE_NOW, null);
                response = null;
            }
        }

        synchronized void release() {
            response = null;
        }
    }
}
