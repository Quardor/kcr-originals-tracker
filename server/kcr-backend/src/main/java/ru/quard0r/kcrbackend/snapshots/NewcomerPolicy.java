package ru.quard0r.kcrbackend.snapshots;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

public final class NewcomerPolicy {

    public static final int NEWCOMER_MONTHS = 6;

    private NewcomerPolicy() {
    }

    public static boolean isNewcomer(LocalDate startDate, LocalDate referenceDate) {
        if (startDate == null || referenceDate == null) {
            return false;
        }
        return !referenceDate.isBefore(startDate) && monthsBetween(startDate, referenceDate) < NEWCOMER_MONTHS;
    }

    public static boolean isAutoNewcomer(LocalDate workStartDate, LocalDate today) {
        if (workStartDate == null || today == null) {
            return false;
        }
        return monthsBetween(workStartDate, today) < NEWCOMER_MONTHS;
    }

    public static LocalDate effectiveStartDate(LocalDate workStartDate, Instant createdAt) {
        if (workStartDate != null) {
            return workStartDate;
        }
        return createdAt == null ? null : createdAt.atZone(ZoneOffset.UTC).toLocalDate();
    }

    public static Instant startInstant(LocalDate workStartDate, Instant createdAt) {
        LocalDate startDate = effectiveStartDate(workStartDate, createdAt);
        return startDate == null ? null : startDate.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    public static int monthsBetween(LocalDate start, LocalDate end) {
        int months = (end.getYear() - start.getYear()) * 12 + (end.getMonthValue() - start.getMonthValue());
        if (end.getDayOfMonth() < start.getDayOfMonth()) {
            months--;
        }
        return months;
    }
}
