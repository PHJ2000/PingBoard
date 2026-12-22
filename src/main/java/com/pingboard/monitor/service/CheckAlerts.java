package com.pingboard.monitor.service;

import com.pingboard.alert.config.AlertProperties;
import com.pingboard.alert.service.MonitorAlertService;
import com.pingboard.monitor.domain.Monitor;
import com.pingboard.monitor.domain.MonitorStatus;
import com.pingboard.monitor.repository.MonitorRepository;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
class CheckAlerts {
    private final AlertProperties alerts;
    private final MonitorAlertService sender;
    private final MonitorRepository monitors;
    private final TransactionTemplate transaction;

    MonitorStatus notificationFor(Monitor monitor, MonitorStatus previous) {
        if (!alerts.isEnabled()) return null;
        if (monitor.shouldNotifyFailure(alerts.getFailureThreshold())) return MonitorStatus.DOWN;
        if (monitor.shouldNotifyRecovery(previous)) return MonitorStatus.UP;
        return null;
    }

    // The check is already committed. Only reacquire the row after the network call.
    void deliver(Monitor monitor, MonitorStatus notification) {
        boolean delivered = send(monitor, notification);
        transaction.executeWithoutResult(status -> {
            Monitor current = monitors.lockById(monitor.getId())
                    .orElseThrow(() -> new MonitorNotFoundException(monitor.getId()));
            if (!Objects.equals(monitor.getUrl(), current.getUrl())
                    || !Objects.equals(monitor.getLastCheckedAt(), current.getLastCheckedAt())
                    || current.getStatus() != notification) return;
            if (delivered) current.markAlertSent(notification, Instant.now());
            else current.markAlertFailure(Instant.now());
        });
    }

    private boolean send(Monitor monitor, MonitorStatus notification) {
        try {
            if (notification == MonitorStatus.DOWN) sender.notifyFailure(monitor);
            else sender.notifyRecovery(monitor);
            return true;
        } catch (RuntimeException ex) {
            // Do not log webhook URLs or credentials. A later eligible check can retry.
            log.warn("Alert delivery failed for monitor {}", monitor.getId());
            return false;
        }
    }
}
