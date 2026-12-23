package com.pingboard.monitor.service;

import com.pingboard.alert.config.AlertProperties;
import com.pingboard.monitor.api.dto.MonitorResponse;
import com.pingboard.monitor.api.dto.CheckResultResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Isolation;
import com.pingboard.monitor.domain.Incident;
import com.pingboard.monitor.domain.MonitorStatus;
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
    private final CheckSchedule schedule;

    public record Hour(int hour, long total, long successes) {}
    public record Status(MonitorResponse monitor, List<Hour> hours) {}
    public record Desk(Instant now, Instant since, List<String> targets, List<Status> services,
                       List<Incident> open, List<Incident> recent, boolean alertsEnabled, int threshold,
                       boolean scheduledChecks) {}

    private static final int PAGE_SIZE = 25;
    public record Evidence(List<CheckResultResponse> checks, Long nextAfter, long failures,
                           String outcome, CheckResultResponse recovery) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Evidence evidence(Long id, long after) {
        if (after < 0) throw new IllegalArgumentException("점검 번호를 확인하세요.");
        Incident incident = incidents.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("해당 장애를 찾지 못했습니다."));
        Instant until = incident.getClosedAt() == null ? Instant.now() : incident.getClosedAt();
        var rows = checks.incidentChecks(incident.getMonitorId(), after, incident.getOpenedAt(), until,
                "RECOVERED".equals(incident.getOutcome()), PageRequest.of(0, PAGE_SIZE + 1));
        Long next = rows.size() > PAGE_SIZE ? rows.get(PAGE_SIZE - 1).getId() : null;
        CheckResultResponse recovery = "RECOVERED".equals(incident.getOutcome())
                ? checks.findFirstByMonitorIdAndCheckedAtAndStatus(incident.getMonitorId(), until, MonitorStatus.UP)
                        .map(CheckResultResponse::from).orElse(null)
                : null;
        return new Evidence(rows.stream().limit(PAGE_SIZE).map(CheckResultResponse::from).toList(),
                next, incident.getFailures(), incident.getOutcome(), recovery);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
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
                alerts.isEnabled(), alerts.getFailureThreshold(), schedule.enabled());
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
