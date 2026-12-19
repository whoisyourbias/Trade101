package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.stock.gateway.StockMasterGateway.Stock;
import com.trade101.domain.stock.service.StockSearchCatalog.Entry;
import com.trade101.domain.stock.service.StockSearchCatalog.Listing;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StockSearchCatalogTest {
    private static final Instant LOADED_AT = Instant.parse("2026-12-18T22:30:00Z");

    private static final StockSearchCatalog CATALOG = StockSearchCatalog.of(List.of(
            kospi("005930", "삼성전자"),
            kospi("005935", "삼성전자우"),
            kospi("066570", "LG전자"),
            kospi("03473K", "SK우"),
            kosdaq("0015G0", "그린광학"),
            kosdaq("059300", "산업은행")), LOADED_AT);

    @Test
    @DisplayName("종목명 일부로 검색하면 이름에 검색어가 들어간 종목을 종목코드순으로 반환한다")
    void search_returnsNameMatchesInCodeOrder_partialName() {
        // given
        String query = "삼성전";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).extracting(Entry::stockCode).containsExactly("005930", "005935");
        assertThat(result.get(0).stockName()).isEqualTo("삼성전자");
        assertThat(result.get(0).market()).isEqualTo(StockMarket.KOSPI);
    }

    @Test
    @DisplayName("종목코드 전체로 검색하면 앞자리 0을 보존한 해당 종목만 반환한다")
    void search_returnsExactCodeMatch_fullCode() {
        // given
        String query = "005930";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).singleElement().satisfies(entry -> {
            assertThat(entry.stockCode()).isEqualTo("005930");
            assertThat(entry.stockName()).isEqualTo("삼성전자");
        });
    }

    @Test
    @DisplayName("종목코드 일부는 코드 일치로 보지 않는다")
    void search_returnsEmpty_partialCode() {
        // given
        String query = "00593";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("검색어 앞뒤 공백을 제거하고 검색한다")
    void search_ignoresSurroundingSpaces_paddedQuery() {
        // given
        String query = "  삼성전  ";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).extracting(Entry::stockCode).containsExactly("005930", "005935");
    }

    @Test
    @DisplayName("영문이 섞인 종목코드는 소문자로 입력해도 찾는다")
    void search_matchesCodeIgnoringCase_lowerCaseCode() {
        // given
        String query = "03473k";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).extracting(Entry::stockCode).containsExactly("03473K");
    }

    @Test
    @DisplayName("영문이 들어간 종목명은 대소문자를 구분하지 않고 찾는다")
    void search_matchesNameIgnoringCase_lowerCaseName() {
        // given
        String query = "lg전";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).extracting(Entry::stockName).containsExactly("LG전자");
    }

    @Test
    @DisplayName("종목명과 종목코드에 모두 일치해도 결과에는 한 번만 나온다")
    void search_returnsOnce_nameAndCodeBothMatch() {
        // given
        StockSearchCatalog catalog = StockSearchCatalog.of(List.of(
                kospi("000100", "유한양행"), kospi("000110", "000100 테스트")), LOADED_AT);

        // when
        List<Entry> result = catalog.search("000100");

        // then
        assertThat(result).extracting(Entry::stockCode).containsExactly("000100", "000110");
    }

    @Test
    @DisplayName("일치하는 종목이 20건을 넘으면 종목코드순 앞 20건만 반환한다")
    void search_returnsFirstTwentyInCodeOrder_moreThanTwentyMatches() {
        // given
        List<Listing> listings = new ArrayList<>();
        for (int index = 25; index >= 1; index--) {
            listings.add(kospi(String.format("%06d", index), "삼성테스트" + index));
        }
        StockSearchCatalog catalog = StockSearchCatalog.of(listings, LOADED_AT);

        // when
        List<Entry> result = catalog.search("삼성");

        // then
        assertThat(result).hasSize(20);
        assertThat(result.get(0).stockCode()).isEqualTo("000001");
        assertThat(result.get(19).stockCode()).isEqualTo("000020");
    }

    @Test
    @DisplayName("일치하는 종목이 없으면 빈 목록을 반환한다")
    void search_returnsEmpty_noMatch() {
        // given
        String query = "없는종목";

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("종목명 길이를 크게 넘는 검색어는 빈 목록을 반환한다")
    void search_returnsEmpty_veryLongQuery() {
        // given
        String query = "삼".repeat(200);

        // when
        List<Entry> result = CATALOG.search(query);

        // then
        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("같은 종목코드가 여러 번 들어오면 먼저 들어온 항목을 유지한다")
    void of_keepsFirstListing_duplicateCode() {
        // given
        List<Listing> listings = List.of(kospi("005930", "삼성전자"), kosdaq("005930", "중복"));

        // when
        StockSearchCatalog catalog = StockSearchCatalog.of(listings, LOADED_AT);

        // then
        assertThat(catalog.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.stockName()).isEqualTo("삼성전자");
            assertThat(entry.market()).isEqualTo(StockMarket.KOSPI);
        });
        assertThat(catalog.loadedAt()).isEqualTo(LOADED_AT);
    }

    @Test
    @DisplayName("빈 종목 목록으로는 카탈로그를 만들 수 없다")
    void of_throwsException_emptyListings() {
        // given
        List<Listing> listings = List.of();

        // when & then
        assertThatThrownBy(() -> StockSearchCatalog.of(listings, LOADED_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("3,000종목 목록에서 검색은 1회 평균 1ms 안에 끝난다")
    void search_finishesWithinOneMillisecondOnAverage_threeThousandStocks() {
        // given
        List<Listing> listings = new ArrayList<>();
        for (int index = 0; index < 3_000; index++) {
            listings.add(kospi(String.format("%06d", index), "테스트종목" + index));
        }
        StockSearchCatalog catalog = StockSearchCatalog.of(listings, LOADED_AT);
        for (int warmUp = 0; warmUp < 200; warmUp++) {
            catalog.search("없는종목");
        }

        // when
        long started = System.nanoTime();
        for (int repeat = 0; repeat < 1_000; repeat++) {
            catalog.search("없는종목");
        }
        long averageNanos = (System.nanoTime() - started) / 1_000;

        // then
        assertThat(averageNanos).isLessThan(1_000_000L);
    }

    private static Listing kospi(String code, String name) {
        return new Listing(StockMarket.KOSPI, new Stock(code, name));
    }

    private static Listing kosdaq(String code, String name) {
        return new Listing(StockMarket.KOSDAQ, new Stock(code, name));
    }
}
