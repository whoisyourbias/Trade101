package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.TutorHomeResponse;
import com.trade101.global.error.ErrorDetail;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "튜터 튜토리얼")
@SecurityRequirement(name = "memberSession")
public interface TutorHomeApi {
    @Operation(summary = "튜터 홈 조회", description = """
            홈에 진입하거나 수업에서 돌아올 때 전체 수업을 조회합니다.
            완료·미완료 필터는 받은 목록의 status로 적용합니다. 이력 조회에 실패하면 상태를 반환하지 않습니다.
            """)
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "전체 수업과 회원별 진행 상태", useReturnTypeSchema = true,
                headers = @Header(name = "Cache-Control", required = true, schema = @Schema(example = "no-store"))),
        @ApiResponse(responseCode = "401", description = "AUTH_REQUIRED · 로그인이 필요합니다.",
                headers = @Header(name = "Cache-Control", required = true, schema = @Schema(example = "no-store")),
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = TutorHomeError.class),
                        examples = @ExampleObject(name = "AuthRequired", value = """
                                {"success":false,"data":null,"error":{"code":"AUTH_REQUIRED","message":"로그인이 필요합니다."}}
                                """))),
        @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR · 서버 오류가 발생했습니다.",
                headers = @Header(name = "Cache-Control", required = true, schema = @Schema(example = "no-store")),
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = TutorHomeError.class),
                        examples = @ExampleObject(name = "InternalError", value = """
                                {"success":false,"data":null,"error":{"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다."}}
                                """)))
    })
    com.trade101.global.response.ApiResponse<TutorHomeResponse> getTutorHome(@Parameter(hidden = true) Identity identity);

    @Schema(requiredProperties = {"success", "data", "error"})
    record TutorHomeError(@Schema(allowableValues = "false") boolean success,
            @Schema(types = "null") Object data, ErrorDetail error) {
    }
}
