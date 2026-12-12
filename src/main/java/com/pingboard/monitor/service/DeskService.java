package com.pingboard.monitor.service;

import com.pingboard.alert.config.AlertProperties;
import com.pingboard.monitor.api.dto.MonitorResponse;
import com.pingboard.monitor.domain.Incident;
import com.pingboard.monitor.repository.CheckResultRepository;
import com.pingboard.monitor.repository.IncidentRepository;
import com.pingboard.monitor.repository.MonitorRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DeskService {
    private final MonitorRepository monitors;
    private final IncidentRepository incidents;
    private final CheckResultRepository checks;
    private final TargetCatalog targets;
    private final AlertProperties alerts;

    public record Hour(int hour, long total, long successes) {}
    public record Status(MonitorResponse monitor, List<Hour> hours) {}
    public record Desk(Instant now, Instant since, List<String> targets, List<Status> services,
                       List<Incident> open, List<Incident> recent, boolean alertsEnabled, int threshold) {}

    @Transactional(readOnly = true)
    public Desk overview() {
        Instant now = Instant.now();
        Instant end = now.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        Instant start = end.minus(24, ChronoUnit.HOURS);
        Map<Long, List<Hour>> groups = new HashMap<>();
        for (Object[] row : checks.buckets(start, end, start.getEpochSecond())) {
            long id = ((Number) row[0]).longValue();
            groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new Hour(
                    ((Number) row[1]).intValue(), ((Number) row[2]).longValue(), ((Number) row[3]).longValue()));
        }
        var statuses = monitors.findAll().stream()
                .map(m -> new Status(MonitorResponse.from(m), groups.getOrDefault(m.getId(), List.of())))
                .toList();
        return new Desk(now, start, targets.entries(), statuses, incidents.findAllByClosedAtIsNullOrderByOpenedAtDesc(),
                incidents.findTop100ByClosedAtGreaterThanEqualOrderByClosedAtDesc(now.minus(30, ChronoUnit.DAYS)),
                alerts.isEnabled(), alerts.getFailureThreshold());
    }

    @Transactional
    public Incident acknowledge(Long id, String operator) {
        var incident = lock(id);
        incident.acknowledge(operator, Instant.now());
        return incident;
    }

    @Transactional
    public Incident handoff(Long id, String note, Instant expectedTime, String operator) {
        var incident = lock(id);
        incident.recordNote(note, operator, Instant.now(), expectedTime);
        return incident;
    }

    private Incident lock(Long id) {
        return incidents.lockById(id).orElseThrow(() -> new IllegalArgumentException("해당 장애를 찾지 못했습니다."));
    }
}
