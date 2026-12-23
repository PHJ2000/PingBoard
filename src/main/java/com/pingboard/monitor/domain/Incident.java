package com.pingboard.monitor.domain;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A continuous run of failed observations. A pause alone is never a recovery. */
@Getter
@Entity
@Table(name = "incidents", indexes = {
        @Index(name = "ix_incident_recent", columnList = "opened_at"),
        @Index(name = "ix_incident_closed", columnList = "closed_at,id"),
        @Index(name = "ix_incident_open", columnList = "monitor_id,closed_at")
})
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Incident {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "monitor_id", nullable = false)
    private Long monitorId;
    @Column(nullable = false, length = 100)
    private String monitorName;
    @Column(nullable = false, length = 30)
    private String environment;
    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    private Instant acknowledgedAt;
    private String acknowledgedBy;
    private String outcome;
    private long failures;
    private Integer lastHttpStatus;
    @Column(length = 500)
    private String reason;
    @Column(length = 1500)
    private String note;
    private Instant notedAt;
    private String notedBy;
    @Version
    private long revision;

    public Incident(Monitor monitor) {
        monitorId = monitor.getId();
        monitorName = monitor.getName();
        environment = monitor.getEnvironment();
        openedAt = monitor.getLastCheckedAt();
    }

    public void observe(Monitor monitor) {
        failures++;
        reason = monitor.getLastError();
        lastHttpStatus = monitor.getLastHttpStatus();
    }

    public void close(String outcome, Instant when) {
        if (closedAt == null) {
            this.outcome = outcome;
            closedAt = when;
        }
    }

    public void acknowledge(String user, Instant when) {
        if (closedAt != null) throw new IllegalStateException("이미 종료된 장애입니다.");
        if (acknowledgedAt == null) {
            acknowledgedAt = when;
            acknowledgedBy = user;
        }
    }

    public void recordNote(String note, String user, Instant when, Instant expectedTime) {
        // Checks update the failure count in the background. Only concurrent edits
        // to the handoff note should block an operator from saving it.
        if (!java.util.Objects.equals(notedAt, expectedTime)) {
            throw new IllegalStateException("다른 창에서 메모가 바뀌었습니다. 새로고침 후 내용을 확인하세요.");
        }
        this.note = note.strip();
        notedAt = when.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        notedBy = user;
    }
}
