package com.trade101.domain.tutor.content.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnswerSpec(Type type, List<Target> targets, List<Choice> choices, String unit) {
    public AnswerSpec {
        if (targets != null) {
            targets = List.copyOf(targets);
        }
        if (choices != null) {
            choices = List.copyOf(choices);
        }
    }

    public enum Type {
        SELECT, CHOICE, NUMBER
    }

    public record Target(String id, String rowId, String field, String label) {
    }
}
