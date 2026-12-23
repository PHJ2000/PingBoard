package com.pingboard.monitor.service;

import static org.assertj.core.api.Assertions.*;

import com.pingboard.monitor.domain.Incident;
import com.pingboard.monitor.domain.Monitor;
import com.pingboard.monitor.domain.MonitorStatus;
import com.pingboard.monitor.repository.IncidentRepository;
import com.pingboard.monitor.repository.MonitorRepository;
import com.pingboard.monitor.service.IncidentArchive.Filter;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class IncidentArchiveTest {
    @Autowired private IncidentArchive archive;
    @Autowired private IncidentRepository incidents;
    @Autowired private MonitorRepository monitors;
    private final LocalDate day = LocalDate.of(2024, 3, 10);
    private final Instant midnight = Instant.parse("2024-03-10T05:00:00Z");
    private Monitor monitor;

    @BeforeEach
    void prepare() {
        monitor = monitors.save(new Monitor("주문 API", "https://example.com", 60, "staging", Set.of()));
    }

    private long close(Instant end, String outcome, String note) {
        monitor.applyCheckResult(MonitorStatus.DOWN, 503, 53L, "연결 오류", end.minusSeconds(40));
        var row = new Incident(monitor);
        row.observe(monitor);
        if (outcome != null) row.close(outcome, end);
        if (note != null) row.recordNote(note, "operator", end, null);
        return incidents.save(row).getId();
    }

    private Filter filter(String query, String outcome, Long before) {
        return new Filter(day, day, "America/New_York", query, outcome, before);
    }

    @Test
    void closureDayIncludesFirstInstantAndExcludesTheNextMidnightAfterSpringForward() {
        close(midnight.minusSeconds(1), "RECOVERED", null);
        var first = close(midnight, "REPLACED", null);
        var last = close(midnight.plusSeconds(23 * 3600).minusNanos(1000), "RECOVERED", null);
        close(midnight.plusSeconds(23 * 3600), "RECOVERED", null);
        close(midnight, null, null);
        assertThat(archive.search(filter("", "", null), false).incidents())
                .extracting(Incident::getId).containsExactly(last, first);
    }

    @Test
    void cursorUsesIdToBreakTiesEvenWhenANewerRowAppears() {
        long oldest = close(midnight, "RECOVERED", null);
        for (int i = 0; i < 25; ++i) close(midnight, "RECOVERED", null);
        var first = archive.search(filter("", "", null), false);
        assertThat(first.incidents()).hasSize(25);
        assertThat(first.nextBefore()).isEqualTo(first.incidents().getLast().getId());
        close(midnight.plusSeconds(5), "REPLACED", null);
        var next = archive.search(filter("", "", first.nextBefore()), false);
        assertThat(next.incidents()).extracting(Incident::getId).containsExactly(oldest);
        assertThat(next.nextBefore()).isNull();
        assertThat(archive.search(filter("", "", null), true).incidents()).hasSize(27);
    }

    @Test
    void filtersUseLiteralTextInHistoricalFieldsAndSeparateOutcomes() {
        long selected = close(midnight, "REPLACED", "배포 A%_ 보류");
        close(midnight, "RECOVERED", "배포 abc");
        for (String q : new String[]{"주문 api", "STAG", "  연결 ", "  A%_  "}) {
            assertThat(archive.search(filter(q, "REPLACED", null), false).incidents())
                    .extracting(Incident::getId).containsExactly(selected);
        }
        assertThat(archive.search(filter("%", "", null), false).incidents()).hasSize(1);
        assertThat(archive.search(filter("없는 검색어", "", null), true).incidents()).isEmpty();
    }

    @Test
    void rejectsInvalidWindowsCursorsAndPartialExports() {
        var past = close(midnight.minusSeconds(1), "RECOVERED", null);
        var active = close(midnight, null, null);
        for (var filter : new Filter[]{
                filter("", "", past), filter("", "", active),
                new Filter(day, day.plusDays(93), "UTC", "", "", null),
                new Filter(day, day.minusDays(1), "UTC", "", "", null),
                new Filter(day, day, "invalid", "", "", null)}) {
            assertThatIllegalArgumentException().isThrownBy(() -> archive.search(filter, false));
        }
        var row = close(midnight, "RECOVERED", null);
        assertThatIllegalArgumentException().isThrownBy(() -> archive.search(filter("", "", row), true));
        assertThat(archive.search(new Filter(day, day.plusDays(92), "UTC", "", "", null), false)
                .incidents()).hasSize(2);
    }
}
