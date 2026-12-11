package com.growdigitalbridge.leave.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * How much of the day(s) a leave request covers. Only a whole day, the morning half or the afternoon half exist;
 * a half day is always a single date.
 */
public enum DayPart {
    FULL(0, 2),
    MORNING(0, 1),
    AFTERNOON(1, 2);

    private final int from;
    private final int to;

    DayPart(int from, int to) {
        this.from = from;
        this.to = to;
    }

    public boolean isHalfDay() {
        return this != FULL;
    }

    /** Days counted for the balance: whole calendar days, or one half day. */
    public BigDecimal unitsFor(LocalDate start, LocalDate end) {
        return isHalfDay() ? new BigDecimal("0.5") : BigDecimal.valueOf(java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1);
    }

    /**
     * Whether two requests share any part of a day. Each request covers half-day slots (the morning of a date is
     * slot 2n, its afternoon slot 2n+1), so a morning request and an afternoon request on the same date do not clash.
     */
    public static boolean overlaps(LocalDate startA, LocalDate endA, DayPart partA, LocalDate startB, LocalDate endB, DayPart partB) {
        long firstA = startA.toEpochDay() * 2 + partA.from;
        long lastA = endA.toEpochDay() * 2 + partA.to;
        long firstB = startB.toEpochDay() * 2 + partB.from;
        long lastB = endB.toEpochDay() * 2 + partB.to;
        return firstA < lastB && firstB < lastA;
    }
}
