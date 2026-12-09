package com.trade101.infra.mail;

import com.trade101.domain.member.gateway.AuthMailGateway;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

record LocalAuthMailSender(JavaMailSender sender, String from) implements AuthMailGateway {
    @Override
    public void send(String recipient, String subject, String body) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        sender.send(message);
    }
}
