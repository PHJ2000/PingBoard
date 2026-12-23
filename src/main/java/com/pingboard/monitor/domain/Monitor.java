package com.pingboard.monitor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Entity;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "monitors")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Monitor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 500)
    private String url;

    @Column(nullable = false)
    private Integer intervalSeconds;

    @Column(nullable = false, length = 30)
    private String environment;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "monitor_tags", joinColumns = @JoinColumn(name = "monitor_id"))
    @Column(name = "tag", nullable = false, length = 50)
    private Set<String> tags = new LinkedHashSet<>();

    @Column(nullable = false)
    private boolean active;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MonitorStatus status;

    private Integer lastHttpStatus;

    private Long lastLatencyMs;

    @Column(length = 500)
    private String lastError;

    private Instant lastCheckedAt;

    // Null is the original target and keeps existing history visible on upgrade.
    private Instant targetChangedAt;
    private Instant configurationChangedAt;
    private Instant lastAlertFailureAt;

    private Instant lastSuccessCheckedAt;

    @Column(nullable = false)
    private int consecutiveFailures;

    private Instant pausedAt;

    // Existing pauses stay indefinite on upgrade.
    private Instant pausedUntil;

    private Instant lastResumedAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private MonitorStatus lastNotifiedStatus;

    private Instant lastNotifiedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    public Monitor(String name, String url, Integer intervalSeconds, String environment, Set<String> tags) {
        this.name = name;
        this.url = url;
        this.intervalSeconds = intervalSeconds;
        this.environment = environment;
        this.tags = new LinkedHashSet<>(tags);
        this.active = true;
        this.status = MonitorStatus.UNKNOWN;
    }

    public void applyCheckResult(MonitorStatus status, Integer httpStatus, Long latencyMs, String error, Instant checkedAt) {
        // The previous incident has ended even if its recovery message failed.
        // A new run of failures must cross the threshold independently.
        if (this.status == MonitorStatus.UP && status == MonitorStatus.DOWN
                && lastNotifiedStatus == MonitorStatus.DOWN) {
            lastNotifiedStatus = null;
            lastNotifiedAt = null;
        }
        this.status = status;
        this.lastHttpStatus = httpStatus;
        this.lastLatencyMs = latencyMs;
        this.lastError = error;
        this.lastCheckedAt = checkedAt;
        if (status == MonitorStatus.UP) {
            this.lastSuccessCheckedAt = checkedAt;
            this.consecutiveFailures = 0;
            return;
        }
        this.consecutiveFailures += 1;
    }

    public boolean dueAt(Instant now) {
        return active && (lastCheckedAt == null
                || (lastResumedAt != null && lastResumedAt.isAfter(lastCheckedAt))
                || !lastCheckedAt.plusSeconds(intervalSeconds).isAfter(now));
    }

    public void markAlertFailure(Instant when) {
        this.lastAlertFailureAt = when;
    }

    public void pause() {
        if (!active && pausedUntil == null) return;
        pauseUntil(null);
    }

    public void maintenance(int minutes) {
        if (minutes < 1 || minutes > 1440) throw new IllegalArgumentException("정비 시간은 1~1440분입니다.");
        pauseUntil(minutes);
    }

    private void pauseUntil(Integer minutes) {
        configurationChangedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (active) pausedAt = configurationChangedAt;
        active = false;
        pausedUntil = minutes == null ? null : configurationChangedAt.plusSeconds(minutes * 60L);
    }

    public void resume() {
        if (active) return;
        configurationChangedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        this.active = true;
        this.lastResumedAt = configurationChangedAt;
        this.pausedUntil = null;
    }

    public void updateDetails(String name, String url, Integer intervalSeconds, String environment, Set<String> tags) {
        configurationChangedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (!this.url.equals(url)) {
            // A scheduled restart only applies to the original target.
            pausedUntil = null;
            targetChangedAt = configurationChangedAt;
            status = MonitorStatus.UNKNOWN;
            lastCheckedAt = null;
            lastHttpStatus = null;
            lastLatencyMs = null;
            lastError = null;
            lastSuccessCheckedAt = null;
            lastNotifiedAt = null;
            lastNotifiedStatus = null;
            lastAlertFailureAt = null;
            consecutiveFailures = 0;
        }
        this.name = name;
        this.url = url;
        this.intervalSeconds = intervalSeconds;
        this.environment = environment;
        this.tags = new LinkedHashSet<>(tags);
    }

    public boolean shouldNotifyFailure(int failureThreshold) {
        return status == MonitorStatus.DOWN
                && consecutiveFailures >= failureThreshold
                && lastNotifiedStatus != MonitorStatus.DOWN;
    }

    public boolean shouldNotifyRecovery(MonitorStatus previousStatus) {
        return status == MonitorStatus.UP
                && lastNotifiedStatus == MonitorStatus.DOWN;
    }

    public void markAlertSent(MonitorStatus notifiedStatus, Instant notifiedAt) {
        this.lastNotifiedStatus = notifiedStatus;
        this.lastNotifiedAt = notifiedAt;
        this.lastAlertFailureAt = null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.configurationChangedAt = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
