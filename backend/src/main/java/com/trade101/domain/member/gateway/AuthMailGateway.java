package com.trade101.domain.member.gateway;

public interface AuthMailGateway {
    void send(String recipient, String subject, String body);
}
