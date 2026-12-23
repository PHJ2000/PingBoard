package com.pingboard.monitor.service;

import com.pingboard.monitor.api.dto.CreateMonitorRequest;
import com.pingboard.monitor.api.dto.DashboardSummaryResponse;
import com.pingboard.monitor.api.dto.UpdateMonitorRequest;
import com.pingboard.monitor.domain.CheckResult;
import com.pingboard.monitor.domain.Monitor;
import com.pingboard.monitor.domain.MonitorStatus;
import com.pingboard.monitor.repository.CheckResultRepository;
import com.pingboard.monitor.repository.IncidentRepository;
import com.pingboard.monitor.repository.MonitorRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class MonitorService {
    private final MonitorRepository monitors;
    private final CheckResultRepository checks;
    private final IncidentRepository incidents;
    private final CheckRunner runner;
    private final TransactionTemplate transaction;
    private final CheckSchedule schedule;
    private final TargetCatalog targets;

    @Transactional
    public Monitor create(CreateMonitorRequest request) {
        targets.require(request.url());
        return monitors.save(new Monitor(request.name().strip(), request.url(), request.intervalSeconds(),
                request.environment().strip().toLowerCase(Locale.ROOT), sanitizeTags(request.tags())));
    }

    @Transactional(readOnly = true)
    public List<Monitor> findAll(String environment) {
        if (!StringUtils.hasText(environment)) return monitors.findAll();
        return monitors.findAllByEnvironmentIgnoreCaseOrderByIdAsc(environment.trim());
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary(String environment) {
        List<Monitor> all = findAll(environment);
        List<Monitor> active = all.stream().filter(Monitor::isActive).toList();
        long down = active.stream().filter(m -> m.getStatus() == MonitorStatus.DOWN).count();
        long up = active.stream().filter(m -> m.getStatus() == MonitorStatus.UP).count();
        double average = active.stream().map(Monitor::getLastLatencyMs)
                .filter(java.util.Objects::nonNull).mapToLong(Long::longValue).average().orElse(0);
        return new DashboardSummaryResponse(all.size(), active.size(), up, down, Math.round(average));
    }

    @Transactional(readOnly = true)
    public Monitor findById(Long id) {
        return monitors.findById(id).orElseThrow(() -> new MonitorNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<CheckResult> findRecentChecks(Long id) {
        Monitor monitor = findById(id);
        return checks.findTop20ByMonitorIdOrderByCheckedAtDesc(id).stream()
                .filter(c -> monitor.getTargetChangedAt() == null
                        || !c.getCheckedAt().isBefore(monitor.getTargetChangedAt())).toList();
    }

    public CheckResult runCheck(Long monitorId) {
        return runner.run(monitorId, false);
    }

    @Transactional
    public Monitor update(Long id, UpdateMonitorRequest request) {
        return update(id, request, null);
    }

    @Transactional
    public Monitor update(Long id, UpdateMonitorRequest request, String expectedRevision) {
        targets.require(request.url());
        Monitor monitor = locked(id, expectedRevision);
        if (!monitor.getUrl().equals(request.url())) {
            incidents.lockOpenByMonitorId(id)
                    .ifPresent(i -> i.close("REPLACED", Instant.now()));
        }
        monitor.updateDetails(request.name().strip(), request.url(), request.intervalSeconds(),
                request.environment().strip().toLowerCase(Locale.ROOT), sanitizeTags(request.tags()));
        return monitor;
    }

    @Transactional
    public Monitor pause(Long id) {
        return pause(id, null);
    }

    @Transactional
    public Monitor maintenance(Long id, int minutes, String revision) {
        if (!schedule.enabled()) throw new IllegalStateException("자동 점검이 꺼져 정비 후 재개할 수 없습니다.");
        Monitor monitor = locked(id, revision);
        targets.require(monitor.getUrl());
        monitor.maintenance(minutes);
        return monitor;
    }

    @Transactional
    public Monitor pause(Long id, String revision) {
        Monitor monitor = locked(id, revision);
        monitor.pause();
        return monitor;
    }

    public Monitor resume(Long id) {
        return resume(id, null);
    }

    public Monitor resume(Long id, String revision) {
        restart(id, revision, null);
        return findById(id);
    }

    private void restart(Long id, String revision, Instant deadline) {
        Boolean changed = transaction.execute(status -> {
            Monitor monitor = locked(id, revision);
            if (monitor.isActive()) return false;
            // A user can extend or cancel maintenance between the candidate query and the lock.
            if (deadline != null && (monitor.getPausedUntil() == null
                    || monitor.getPausedUntil().isAfter(deadline)
                    || !targets.entries().contains(monitor.getUrl()))) return false;
            targets.require(monitor.getUrl());
            monitor.resume();
            return true;
        });
        if (Boolean.TRUE.equals(changed)) runCheck(id);
    }

    void restartDue(Instant now) {
        runIndependently(monitors.dueForRestart(now), "Restart", id -> restart(id, null, now));
    }

    public void runScheduledChecks() {
        restartDue(Instant.now());
        runIndependently(monitors.activeIds(), "Check", id -> runner.run(id, true));
    }

    private void runIndependently(List<Long> ids, String operation, Consumer<Long> action) {
        for (Long id : ids) {
            try {
                action.accept(id);
            } catch (RuntimeException ex) {
                log.warn("{} unavailable for monitor {} ({})", operation, id, ex.getClass().getSimpleName());
            }
        }
    }

    private Monitor locked(Long id, String revision) {
        Monitor monitor = monitors.lockById(id).orElseThrow(() -> new MonitorNotFoundException(id));
        if (revision != null && !revision.equals(String.valueOf(monitor.getConfigurationChangedAt()))) {
            throw new IllegalStateException("다른 창에서 설정을 변경했습니다. 새로고침 후 다시 시도하세요.");
        }
        return monitor;
    }

    private Set<String> sanitizeTags(List<String> tags) {
        return tags == null ? Set.of() : tags.stream()
                .filter(StringUtils::hasText)
                .map(tag -> tag.trim().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }
}
