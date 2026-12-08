package com.trade101.infra.mail;

import com.trade101.domain.member.gateway.AuthMailGateway;
import software.amazon.awssdk.services.sesv2.SesV2Client;

record SesAuthMailSender(SesV2Client client, String from) implements AuthMailGateway {
    @Override
    public void send(String recipient, String subject, String body) {
        client.sendEmail(request -> request.fromEmailAddress(from)
                .destination(destination -> destination.toAddresses(recipient))
                .content(content -> content.simple(message -> message
                        .subject(value -> value.charset("UTF-8").data(subject))
                        .body(value -> value.text(text -> text.charset("UTF-8").data(body))))));
    }
}
