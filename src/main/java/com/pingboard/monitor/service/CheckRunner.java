package com.pingboard.monitor.service;

import com.pingboard.alert.config.AlertProperties;
import com.pingboard.alert.service.MonitorAlertService;
import com.pingboard.monitor.domain.*;
import com.pingboard.monitor.repository.*;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
public class CheckRunner {
    private final MonitorRepository monitors;
    private final CheckResultRepository checks;
    private final IncidentRepository incidents;
    private final HttpPingClient http;
    private final TargetCatalog targets;
    private final AlertProperties alerts;
    private final MonitorAlertService sender;
    private final TransactionTemplate transaction;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public CheckResult run(Long id, boolean scheduled) {
        if (!running.add(id)) {
            if (scheduled) return null;
            throw new IllegalStateException("이미 점검 중입니다. 잠시 후 새로고침하세요.");
        }
        try {
            Monitor snapshot = monitors.findById(id).orElseThrow(() -> new MonitorNotFoundException(id));
            if (scheduled && (!snapshot.dueAt(Instant.now()) || !targets.entries().contains(snapshot.getUrl()))) {
                return null;
            }
            if (!snapshot.isActive()) throw new IllegalStateException("일시정지한 서비스입니다. 먼저 재개하세요.");
            targets.require(snapshot.getUrl());

            // A slow health endpoint must not hold a database connection or a write lock.
            PingResult result = http.ping(snapshot.getUrl());
            Saved saved = transaction.execute(status -> record(snapshot, result));
            if (saved == null) throw new IllegalStateException("점검 내용이 저장되지 않았습니다.");
            if (saved.notification() != null) {
                deliver(saved.monitor(), saved.notification());
            }
            return saved.check();
        } finally {
            running.remove(id);
        }
    }

    private Saved record(Monitor snapshot, PingResult ping) {
        Monitor monitor = locked(snapshot.getId());
        if (!monitor.isActive() || !Objects.equals(monitor.getConfigurationChangedAt(), snapshot.getConfigurationChangedAt())
                || !Objects.equals(snapshot.getLastCheckedAt(), monitor.getLastCheckedAt())) {
            throw new IllegalStateException("점검 중 서비스 설정이나 상태가 변경됐습니다. 새로고침하세요.");
        }
        Instant at = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        MonitorStatus previous = monitor.getStatus();
        monitor.applyCheckResult(ping.status(), ping.httpStatus(), ping.latencyMs(), ping.errorMessage(), at);
        CheckResult check = checks.save(new CheckResult(monitor, ping.status(), ping.httpStatus(),
                ping.latencyMs(), ping.errorMessage()));
        var open = incidents.lockOpenByMonitorId(monitor.getId());
        if (monitor.getStatus() == MonitorStatus.DOWN) {
            Incident incident = open.orElseGet(() -> new Incident(monitor));
            incident.observe(monitor);
            incidents.save(incident);
        } else {
            open.ifPresent(incident -> incident.close("RECOVERED", at));
        }
        MonitorStatus notify = null;
        if (alerts.isEnabled()) {
            if (monitor.shouldNotifyFailure(alerts.getFailureThreshold())) notify = MonitorStatus.DOWN;
            else if (monitor.shouldNotifyRecovery(previous)) notify = MonitorStatus.UP;
        }
        return new Saved(check, monitor, notify);
    }

    private void deliver(Monitor monitor, MonitorStatus notification) {
        boolean sent;
        try {
            if (notification == MonitorStatus.DOWN) sender.notifyFailure(monitor);
            else sender.notifyRecovery(monitor);
            sent = true;
        } catch (RuntimeException ex) {
            // Never log a webhook URL or credentials, and retry on the next eligible check.
            log.warn("Alert delivery failed for monitor {}", monitor.getId());
            sent = false;
        }
        boolean delivered = sent;
        transaction.executeWithoutResult(status -> {
            Monitor current = locked(monitor.getId());
            if (!Objects.equals(monitor.getUrl(), current.getUrl())
                    || !Objects.equals(monitor.getLastCheckedAt(), current.getLastCheckedAt())
                    || current.getStatus() != notification) return;
            if (delivered) current.markAlertSent(notification, Instant.now());
            else current.markAlertFailure(Instant.now());
        });
    }

    private Monitor locked(Long id) {
        return monitors.lockById(id).orElseThrow(() -> new MonitorNotFoundException(id));
    }

    private record Saved(CheckResult check, Monitor monitor, MonitorStatus notification) {}
}
