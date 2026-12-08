package ru.quard0r.kcrbackend.analytics.model;

import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

public enum ExportKind
{
    TABLE("table"),

    ANALYTICS_SUMMARY("analytics_summary"),

    ANALYTICS_DYNAMICS("analytics_dynamics"),

    ANALYTICS_TOP_DEBT("analytics_top_debt"),

    ANALYTICS_OPERATORS("analytics_operators");

    private final String value;

    ExportKind(String value)
    {
        this.value = value;
    }

    public String getValue()
    {
        return value;
    }

    public static ExportKind parse(String value)
    {
        for (ExportKind kind : values())
        {
            if (kind.value.equals(value))
            {
                return kind;
            }
        }
        throw new DomainException(ErrorCode.INVALID_REQUEST_PARAMETER, "Unknown export kind: " + value);
    }
}
