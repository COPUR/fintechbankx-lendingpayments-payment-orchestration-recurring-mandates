package com.enterprise.openfinance.definedschedule.domain.port.out;

import java.time.Clock;
import java.time.LocalDate;

@FunctionalInterface
public interface ScheduleBusinessDatePort {

    LocalDate currentBusinessDate(Clock clock);
}
