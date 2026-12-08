package com.trade101.domain.member.service;

import com.trade101.domain.member.gateway.AuthMailGateway;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
public class AuthMailDelivery {
    public record Requested(String recipient, String subject, String link) {
        @Override
        public String toString() {
            return "AuthMailRequested";
        }
    }

    private final ObjectProvider<AuthMailGateway> gateway;
    private final Executor executor;

    public AuthMailDelivery(ObjectProvider<AuthMailGateway> gateway, @Qualifier("authMailExecutor") Executor executor) {
        this.gateway = gateway;
        this.executor = executor;
    }

    @TransactionalEventListener
    public void afterCommit(Requested mail) {
        try {
            executor.execute(() -> deliver(mail));
        } catch (RejectedExecutionException exception) {
            log.warn("auth_mail_queue_full");
        }
    }

    private void deliver(Requested mail) {
        try {
            AuthMailGateway sender = gateway.getIfAvailable();
            if (sender == null) {
                log.warn("auth_mail_transport_unconfigured");
                return;
            }
            sender.send(mail.recipient(), mail.subject(), "Trade101에서 계속하려면 아래 링크를 여세요.\n\n" + mail.link());
        } catch (RuntimeException exception) {
            log.warn("auth_mail_delivery_unconfirmed type={}", exception.getClass().getSimpleName());
        }
    }
}
