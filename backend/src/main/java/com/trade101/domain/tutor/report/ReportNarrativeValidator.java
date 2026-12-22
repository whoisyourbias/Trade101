package com.trade101.domain.tutor.report;

import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
import org.springframework.stereotype.Component;

@Component
public class ReportNarrativeValidator {
    public ReportNarrative validate(ReportNarrative narrative, boolean hasComparableHistory) {
        if (narrative == null) {
            throw new ReportWritingFailure(FailureType.INVALID_NARRATIVE);
        }
        requireText(narrative.summary(), 100);
        requireText(narrative.strengths(), 400);
        requireText(narrative.improvements(), 400);
        requireText(narrative.advice(), 200);
        String growth = hasComparableHistory ? narrative.growth() : null;
        if (growth != null) {
            requireLength(growth, 400);
        }
        return new ReportNarrative(narrative.summary(), narrative.strengths(), narrative.improvements(),
                growth, narrative.advice());
    }

    private void requireText(String text, int maxLength) {
        if (text == null || text.codePoints().allMatch(codePoint -> Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint))) {
            throw new ReportWritingFailure(FailureType.INVALID_NARRATIVE);
        }
        requireLength(text, maxLength);
    }

    private void requireLength(String text, int maxLength) {
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw new ReportWritingFailure(FailureType.INVALID_NARRATIVE);
        }
    }
}
