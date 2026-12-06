package ru.quard0r.kcrbackend.clients;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

@Service
public class BusinessDateService
{
    private final Clock clock;
    private final ZoneId businessZone;

    public BusinessDateService(Clock clock,
                               @Value("${app.business-zone:Europe/Moscow}") String businessZone)
    {
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    public LocalDate today()
    {
        return LocalDate.now(clock.withZone(businessZone));
    }
}
