package com.growdigitalbridge.leave.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.growdigitalbridge.leave.domain.DayPart;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DayPartTest {

    private static final LocalDate D1 = LocalDate.of(2027, 3, 1);
    private static final LocalDate D2 = D1.plusDays(1);
    private static final LocalDate D3 = D1.plusDays(2);

    @Test
    void morningAndAfternoonOfTheSameDateDoNotClash() {
        assertThat(DayPart.overlaps(D1, D1, DayPart.MORNING, D1, D1, DayPart.AFTERNOON)).isFalse();
        assertThat(DayPart.overlaps(D1, D1, DayPart.AFTERNOON, D1, D1, DayPart.MORNING)).isFalse();
    }

    @Test
    void theSameHalfOrAWholeDayClashes() {
        assertThat(DayPart.overlaps(D1, D1, DayPart.MORNING, D1, D1, DayPart.MORNING)).isTrue();
        assertThat(DayPart.overlaps(D1, D1, DayPart.MORNING, D1, D1, DayPart.FULL)).isTrue();
        assertThat(DayPart.overlaps(D1, D1, DayPart.FULL, D1, D1, DayPart.AFTERNOON)).isTrue();
    }

    @Test
    void multiDayRangesClashOnlyWhenTheyShareADay() {
        assertThat(DayPart.overlaps(D1, D2, DayPart.FULL, D2, D3, DayPart.FULL)).isTrue();
        assertThat(DayPart.overlaps(D1, D1, DayPart.FULL, D2, D3, DayPart.FULL)).isFalse();
        assertThat(DayPart.overlaps(D1, D3, DayPart.FULL, D2, D2, DayPart.AFTERNOON)).isTrue();
    }

    @Test
    void unitsCountWholeDaysOrHalfADay() {
        assertThat(DayPart.FULL.unitsFor(D1, D3)).isEqualByComparingTo(new BigDecimal("3"));
        assertThat(DayPart.MORNING.unitsFor(D1, D1)).isEqualByComparingTo(new BigDecimal("0.5"));
        assertThat(DayPart.AFTERNOON.unitsFor(D1, D1)).isEqualByComparingTo(new BigDecimal("0.5"));
        assertThat(DayPart.FULL.isHalfDay()).isFalse();
        assertThat(DayPart.MORNING.isHalfDay()).isTrue();
    }
}
