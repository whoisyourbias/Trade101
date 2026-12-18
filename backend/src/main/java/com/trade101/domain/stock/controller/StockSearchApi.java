package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.StockSearchResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "종목 검색", description = "코스피·코스닥 종목을 이름이나 종목코드로 찾습니다. 로그인·CSRF 토큰·키움 연결이 필요하지 않습니다.")
public interface StockSearchApi {

    @Operation(summary = "국내 종목 검색", description = """
            서버가 보관한 코스피·코스닥 종목 목록에서 검색합니다. 로그인 없이 호출할 수 있습니다.
            종목명은 검색어를 포함하면, 종목코드는 검색어와 같으면 일치합니다. 영문 대소문자는 구분하지 않습니다.
            결과는 종목코드 오름차순으로 최대 20건이며, 일치하는 종목이 없으면 빈 목록입니다.
            """)
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "검색 성공. 일치하는 종목이 없으면 items가 빈 목록입니다.",
                content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                        {"success":true,"data":{"items":[{"stockCode":"005930","stockName":"삼성전자","market":"KOSPI"}]},"error":null}
                        """))),
        @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 검색어가 없거나 공백뿐입니다.",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = com.trade101.global.response.ApiResponse.class),
                        examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"INVALID_INPUT","message":"잘못된 요청입니다."}}
                        """))),
        @ApiResponse(responseCode = "503", description = "STOCK_SEARCH_NOT_READY: 서버 시작 후 종목 목록을 아직 한 번도 받지 못했습니다. 잠시 후 다시 요청하세요.",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = com.trade101.global.response.ApiResponse.class),
                        examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"STOCK_SEARCH_NOT_READY","message":"종목 목록을 준비하고 있습니다."}}
                        """)))
    })
    com.trade101.global.response.ApiResponse<StockSearchResponse> search(
            @Parameter(description = "검색어. 앞뒤 공백은 제거합니다. 종목명 일부 또는 종목코드 6자리.", required = true,
                    example = "삼성전", schema = @Schema(minLength = 1))
            String query);
}
