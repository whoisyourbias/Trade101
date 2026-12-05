package com.trade101.global.realtime;

import java.util.Objects;

public record EventAudience(Scope scope, Long memberId) {
    public EventAudience {
        Objects.requireNonNull(scope);
        if (scope == Scope.SERVICE && memberId != null) {
            throw new IllegalArgumentException("Service audience cannot have a member");
        }
        if (scope == Scope.MEMBER && (memberId == null || memberId <= 0)) {
            throw new IllegalArgumentException("Member audience requires a positive member ID");
        }
    }

    public static EventAudience service() {
        return new EventAudience(Scope.SERVICE, null);
    }

    public static EventAudience member(long memberId) {
        return new EventAudience(Scope.MEMBER, memberId);
    }

    public enum Scope { SERVICE, MEMBER }
}
