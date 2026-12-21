package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = """
        ANSWER는 stepId와 answer만 제출합니다. SELECT는 targetId, CHOICE는 choiceId, NUMBER는 숫자 value와 unit이 필요합니다.
        HOLD는 주문 필드 없이, BUY·SELL은 종목·주문 유형·양수 수량을 전달합니다. LIMIT만 양수 지정가가 필요합니다.
        """)
public record TutorActionRequest(String stepId, ActionType action, String symbol, OrderType orderType,
        Integer quantity, Long limitPrice, Answer answer) {
    public Attempt toAttempt() {
        if (answer != null) {
            if (action != null || symbol != null || orderType != null || quantity != null || limitPrice != null) {
                throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
            }
            return new Attempt.Submission(stepId, answer);
        }
        return new SandboxAction(stepId, action, symbol, orderType, quantity, limitPrice);
    }
}
