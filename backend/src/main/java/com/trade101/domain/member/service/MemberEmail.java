package com.trade101.domain.member.service;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.IDN;
import java.util.Locale;

record MemberEmail(String delivery, String lookup) {
    static MemberEmail parse(String input) {
        if (input == null || input.length() > 1024) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String trimmed = input.strip();
        int separator = trimmed.lastIndexOf('@');
        if (separator < 1) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String local = trimmed.substring(0, separator);
        try {
            String domain = IDN.toASCII(trimmed.substring(separator + 1), IDN.USE_STD3_ASCII_RULES);
            String address = local + "@" + domain;
            InternetAddress parsed = new InternetAddress(address, true);
            parsed.validate();
            if (!address.equals(parsed.getAddress()) || parsed.getPersonal() != null || domain.isEmpty()
                    || local.length() > 64 || address.length() > 254
                    || local.chars().anyMatch(c -> c <= 32 || c >= 127)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return new MemberEmail(address, local + "@" + domain.toLowerCase(Locale.ROOT));
        } catch (AddressException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
