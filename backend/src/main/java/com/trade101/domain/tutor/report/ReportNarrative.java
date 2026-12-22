package com.trade101.domain.tutor.report;

public record ReportNarrative(String summary, String strengths, String improvements, String growth, String advice) {
    public static final String JSON_SCHEMA = """
            {
              "type": "object", "additionalProperties": false,
              "required": ["summary", "strengths", "improvements", "growth", "advice"],
              "properties": {
                "summary": {"type": "string"},
                "strengths": {"type": "string"},
                "improvements": {"type": "string"},
                "growth": {"type": ["string", "null"]},
                "advice": {"type": "string"}
              }
            }
            """;
}
