package com.mockinvestment.security.domain.order;

import com.mockinvestment.security.domain.order.service.TickSize;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class TickSizeTest {

    @ParameterizedTest(name = "{0}원의 호가 단위는 {1}원")
    @CsvSource({
            "1, 1", "1999, 1",
            "2000, 5", "4995, 5",
            "5000, 10", "19990, 10",
            "20000, 50", "49950, 50",
            "50000, 100", "199900, 100",
            "200000, 500", "499500, 500",
            "500000, 1000", "1250000, 1000"
    })
    void 가격대별_호가_단위(long price, long expected) {
        assertThat(TickSize.of(price)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}원 → {1}")
    @CsvSource({
            "70000, true", "70050, false", "70100, true",   // 5만원 이상 20만원 미만: 100원 단위
            "1999, true", "2001, false", "2005, true",      // 경계: 2,000원부터 5원 단위
            "499500, true", "500500, false", "501000, true", // 경계: 50만원부터 1,000원 단위
            "0, false", "-100, false"
    })
    void 호가_단위에_맞는_가격만_유효하다(long price, boolean valid) {
        assertThat(TickSize.isValid(price)).isEqualTo(valid);
    }
}
