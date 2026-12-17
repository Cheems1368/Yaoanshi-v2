package com.medicine.service.helporder;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class HelpOrderServicePolicyTest {
    @ParameterizedTest
    @CsvSource({
            "2026-12-14T00:29:59, false, 2026-12-14T00:30:00Z",
            "2026-12-14T00:30:00, true,",
            "2026-12-14T09:29:59, true,",
            "2026-12-14T09:30:00, false, 2026-12-15T00:30:00Z",
            "2026-12-18T09:30:00, false, 2026-12-21T00:30:00Z",
            "2026-12-19T00:00:00, false, 2026-12-21T00:30:00Z",
            "2026-12-20T20:00:00, false, 2026-12-21T00:30:00Z"
    })
    void serviceOpeningUsesBeijingTime(String utc, boolean open, String next) {
        var window = HelpOrderServicePolicy.serviceWindow(LocalDateTime.parse(utc));
        assertThat(window.open()).isEqualTo(open);
        assertThat(window.nextOpensAt()).isEqualTo(next);
        assertThat(window.notice()).contains("08:30–17:30");
        assertThat(window.notice().contains("非服务时间")).isEqualTo(!open);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-14T00:25:00, 2, 2026-12-14T02:30:00",
            "2026-12-14T00:30:00, 2, 2026-12-14T02:30:00",
            "2026-12-14T07:30:00, 2, 2026-12-14T09:30:00",
            "2026-12-14T07:31:00, 2, 2026-12-15T00:31:00",
            "2026-12-14T09:30:00, 2, 2026-12-15T02:30:00",
            "2026-12-18T08:30:00, 4, 2026-12-21T03:30:00",
            "2026-12-19T01:00:00, 4, 2026-12-21T04:30:00"
    })
    void deadlineCountsWorkingHoursOnly(String utc, int hours, String expected) {
        assertThat(HelpOrderServicePolicy.responseDueAt(LocalDateTime.parse(utc), hours))
                .isEqualTo(LocalDateTime.parse(expected));
    }
}
