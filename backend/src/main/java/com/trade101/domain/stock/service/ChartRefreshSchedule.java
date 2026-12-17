package com.trade101.domain.stock.service;

import java.time.Duration;
import java.time.Instant;

final class ChartRefreshSchedule {
    private Instant lastStarted;
    private Instant lastSuccess;
    private Instant retryAt;
    private Instant closing;
    private boolean closeStarted;
    private boolean followupDone;
    private boolean dirty;
    private boolean running;
    private int failures;
    private int followupFailures;

    boolean start(Instant now, boolean marketOpen, Instant periodClose) {
        if (periodClose != null && !periodClose.equals(closing)) {
            closing = periodClose;
            closeStarted = false;
            followupDone = false;
            followupFailures = 0;
            // 마감 60초 이후의 첫 조회는 성공해야 최종 확인으로 기록한다.
            if (lastStarted == null && !now.isBefore(closing.plusSeconds(60))) {
                closeStarted = true;
            }
        }
        if (running || retryAt != null && now.isBefore(retryAt)
                || lastStarted != null && now.isBefore(lastStarted.plusSeconds(15))) {
            return false;
        }
        boolean closeDue = closing != null && !now.isBefore(closing) && !closeStarted;
        boolean followupDue = closing != null && !now.isBefore(closing.plusSeconds(60)) && !followupDone;
        boolean quietCheck = lastSuccess != null && !now.isBefore(lastSuccess.plusSeconds(60));
        if (lastStarted == null || closeDue || followupDue || marketOpen && (dirty || quietCheck || retryAt != null)) {
            running = true;
            lastStarted = now;
            dirty = false;
            if (closeDue || followupDue) {
                closeStarted = true;
            }
            return true;
        }
        return false;
    }

    void trade() {
        dirty = true;
    }

    void continueAfter(Instant now) {
        running = false;
        retryAt = now.plusSeconds(15);
    }

    void finish(Instant now, boolean success) {
        running = false;
        boolean followup = closing != null && !lastStarted.isBefore(closing.plusSeconds(60)) && !followupDone;
        if (success) {
            lastSuccess = now;
            retryAt = null;
            failures = 0;
            followupDone |= followup;
        } else if (followup && followupFailures >= 3) {
            followupDone = true;
            retryAt = null;
        } else {
            long delay = Math.min(60, 15L << Math.min(2, followup ? followupFailures++ : failures++));
            retryAt = now.plus(Duration.ofSeconds(delay));
        }
    }
}
