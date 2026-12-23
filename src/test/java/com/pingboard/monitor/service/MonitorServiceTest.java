package com.pingboard.monitor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.pingboard.monitor.repository.IncidentRepository;
import org.junit.jupiter.api.BeforeEach;

import com.pingboard.alert.config.AlertProperties;
import com.pingboard.alert.service.MonitorAlertService;
import com.pingboard.monitor.api.dto.CreateMonitorRequest;
import com.pingboard.monitor.api.dto.UpdateMonitorRequest;
import com.pingboard.monitor.domain.CheckResult;
import com.pingboard.monitor.domain.Monitor;
import com.pingboard.monitor.domain.MonitorStatus;
import com.pingboard.monitor.repository.CheckResultRepository;
import com.pingboard.monitor.repository.MonitorRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@SpringBootTest(properties = {
        "pingboard.alerts.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:service_test;MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.profiles.active=test"
})
class MonitorServiceTest {

    @Autowired
    private MonitorService monitorService;

    @Autowired
    private MonitorRepository monitorRepository;

    @Autowired
    private CheckResultRepository checkResultRepository;

    @Autowired
    private RecordingAlertService recordingAlertService;

    @Autowired
    private StubHttpPingClient stubHttpPingClient;

    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private DeskService desk;

    @BeforeEach
    void reset() {
        incidentRepository.deleteAll();
        checkResultRepository.deleteAll();
        monitorRepository.deleteAll();
        recordingAlertService.failureCount = 0;
        recordingAlertService.recoveryCount = 0;
        recordingAlertService.unavailable = false;
        recordingAlertService.duringFailure = null;
        stubHttpPingClient.throwFor = null;
        stubHttpPingClient.duringCheck = null;
        stubHttpPingClient.nextResult = PingResult.success(200, 42L);
    }

    private Monitor create(String path) {
        return monitorService.create(new CreateMonitorRequest("주문", "https://example.com/" + path, 60, "prod", List.of("ops")));
    }

    @Test
    void createsMonitorAndPersistsManualCheck() {
        Monitor monitor = monitorService.create(new CreateMonitorRequest("OpenAI", "https://example.com", 60, "prod", List.of("public", "critical")));

        CheckResult checkResult = monitorService.runCheck(monitor.getId());

        List<CheckResult> recentChecks = monitorService.findRecentChecks(monitor.getId());
        Monitor persistedMonitor = monitorRepository.findById(monitor.getId()).orElseThrow();

        assertThat(checkResult.getStatus()).isEqualTo(MonitorStatus.UP);
        assertThat(recentChecks).hasSize(1);
        assertThat(checkResultRepository.count()).isEqualTo(1);
        assertThat(persistedMonitor.getStatus()).isEqualTo(MonitorStatus.UP);
        assertThat(persistedMonitor.getLastHttpStatus()).isEqualTo(200);
        assertThat(persistedMonitor.getEnvironment()).isEqualTo("prod");
        assertThat(persistedMonitor.getTags()).containsExactlyInAnyOrder("public", "critical");
    }

    @Test
    void pausesAndResumesMonitor() {
        Monitor monitor = monitorService.create(new CreateMonitorRequest("PingBoard", "https://example.com", 60, "staging", List.of("ops")));

        Monitor paused = monitorService.pause(monitor.getId());
        Monitor resumed = monitorService.resume(monitor.getId());

        assertThat(paused.isActive()).isFalse();
        assertThat(resumed.isActive()).isTrue();
        assertThat(resumed.getLastCheckedAt()).isNotNull();
    }

    @Test
    void sendsFailureAndRecoveryAlertOncePerIncident() {
        Monitor monitor = monitorService.create(new CreateMonitorRequest("Alerted", "https://example.com", 60, "prod", List.of("critical")));

        stubHttpPingClient.nextResult = PingResult.failure(500, 80L, "upstream down");
        monitorService.runCheck(monitor.getId());
        monitorService.runCheck(monitor.getId());
        monitorService.runCheck(monitor.getId());

        stubHttpPingClient.nextResult = PingResult.success(200, 40L);
        monitorService.runCheck(monitor.getId());

        assertThat(recordingAlertService.failureCount).isEqualTo(1);
        assertThat(recordingAlertService.recoveryCount).isEqualTo(1);
    }

    @Test
    void failedRecoveryCannotSuppressTheNextIncidentAlert() {
        var id = create("dev").getId();
        stubHttpPingClient.nextResult = PingResult.failure(502, 5, "bad gateway");
        for (int i = 0; i < 3; i++) monitorService.runCheck(id);
        recordingAlertService.unavailable = true;
        stubHttpPingClient.nextResult = PingResult.success(204, 9);
        monitorService.runCheck(id);
        assertThat(recordingAlertService.recoveryCount).isZero();

        recordingAlertService.unavailable = false;
        stubHttpPingClient.nextResult = PingResult.failure(503, 7, "unavailable");
        for (int i = 0; i < 2; i++) monitorService.runCheck(id);
        assertThat(recordingAlertService.failureCount).isOne();
        for (int i = 0; i < 3; i++) monitorService.runCheck(id);
        assertThat(recordingAlertService.failureCount).isEqualTo(2);
        stubHttpPingClient.nextResult = PingResult.success(200, 3);
        monitorService.runCheck(id);
        monitorService.runCheck(id);
        assertThat(recordingAlertService.recoveryCount).isOne();
        assertThat(desk.overview().recent()).hasSize(2);
    }

    @Test
    void filtersMonitorsByEnvironment() {
        monitorService.create(new CreateMonitorRequest("Prod API", "https://example.com/prod", 60, "prod", List.of("api")));
        monitorService.create(new CreateMonitorRequest("Dev API", "https://example.com/dev", 60, "dev", List.of("api")));

        List<Monitor> prodMonitors = monitorService.findAll("prod");

        assertThat(prodMonitors).isNotEmpty();
        assertThat(prodMonitors).allMatch(monitor -> monitor.getEnvironment().equals("prod"));
        assertThat(prodMonitors.stream().map(Monitor::getName)).contains("Prod API");
    }

    @Test
    void updatesMonitorDetailsWithoutRecreatingIt() {
        Monitor monitor = monitorService.create(new CreateMonitorRequest("Old API", "https://example.com/old", 60, "dev", List.of("legacy")));

        Monitor updated = monitorService.update(
                monitor.getId(),
                new UpdateMonitorRequest("New API", "https://example.com/new", 120, "prod", List.of("critical", "public"))
        );

        assertThat(updated.getId()).isEqualTo(monitor.getId());
        assertThat(updated.getName()).isEqualTo("New API");
        assertThat(updated.getUrl()).isEqualTo("https://example.com/new");
        assertThat(updated.getIntervalSeconds()).isEqualTo(120);
        assertThat(updated.getEnvironment()).isEqualTo("prod");
        assertThat(updated.getTags()).containsExactlyInAnyOrder("critical", "public");
    }

    @Test
    void onlyDueChecksRunAndOneFailureDoesNotRollbackTheRest() {
        Monitor first = create("dev");
        Monitor second = create("prod");
        stubHttpPingClient.throwFor = first.getUrl();
        monitorService.runScheduledChecks();
        monitorService.runScheduledChecks();
        assertThat(monitorService.findRecentChecks(first.getId())).isEmpty();
        assertThat(monitorService.findRecentChecks(second.getId())).hasSize(1);
        var checked = monitorService.findById(second.getId());
        assertThat(checked.dueAt(checked.getLastCheckedAt().plusSeconds(59))).isFalse();
        assertThat(checked.dueAt(checked.getLastCheckedAt().plusSeconds(60))).isTrue();
    }

    @Test
    void simultaneousChecksAndResultsAfterPauseAreRejected() {
        var id = create("prod").getId();
        stubHttpPingClient.duringCheck = () -> {
            assertThatThrownBy(() -> monitorService.runCheck(id)).isInstanceOf(IllegalStateException.class);
            monitorService.pause(id);
        };
        assertThatThrownBy(() -> monitorService.runCheck(id)).isInstanceOf(IllegalStateException.class);
        assertThat(monitorService.findRecentChecks(id)).isEmpty();
        assertThat(monitorService.findById(id).isActive()).isFalse();
    }

    @Test
    void incidentStaysOpenWhilePausedAndHandoffIsPreservedAfterRecovery() {
        Long id = create("prod").getId();
        stubHttpPingClient.nextResult = PingResult.failure(503, 18, "HTTP 503");
        monitorService.runCheck(id);
        monitorService.runCheck(id);
        monitorService.pause(id);
        var status = desk.overview();
        assertThat(status.open()).hasSize(1);
        assertThat(status.open().getFirst().getFailures()).isEqualTo(2);
        assertThat(monitorService.getSummary(null).downMonitors()).isZero();
        var series = status.services().getFirst().hours();
        assertThat(series).hasSize(1);
        assertThat(series.getFirst().hour()).isEqualTo(23);
        assertThat(series.getFirst().total()).isEqualTo(2);
        assertThat(series.getFirst().successes()).isZero();
        var incident = status.open().getFirst().getId();
        var ack = desk.acknowledge(incident, "운영자");
        assertThat(ack.getAcknowledgedAt()).isNotNull();
        var note = desk.handoff(incident, "서비스 확인 중", null, "운영자");
        assertThatThrownBy(() -> desk.handoff(incident, "덮어쓰기", null, "다른 사람"))
                .isInstanceOf(IllegalStateException.class);
        desk.handoff(incident, "배포 복구", note.getNotedAt(), "운영자");
        stubHttpPingClient.nextResult = PingResult.success(204, 12);
        monitorService.resume(id);
        var after = desk.overview();
        assertThat(after.open()).isEmpty();
        assertThat(after.recent()).hasSize(1);
        assertThat(after.recent().getFirst().getNote()).isEqualTo("배포 복구");
        assertThat(after.recent().getFirst().getOutcome()).isEqualTo("RECOVERED");
        assertThat(after.services().getFirst().hours().getFirst().successes()).isOne();
    }

    @Test
    void changeOfTargetResetsObservationsWithoutInventingRecovery() {
        var original = create("old");
        stubHttpPingClient.nextResult = PingResult.failure(null, 12, "unavailable");
        monitorService.runCheck(original.getId());
        var change = new UpdateMonitorRequest("새 대상", "https://example.com/new", 90, "demo", List.of());
        monitorService.update(original.getId(), change, original.getConfigurationChangedAt().toString());
        assertThatThrownBy(() -> monitorService.update(original.getId(), change, original.getConfigurationChangedAt().toString()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(desk.overview().recent().getFirst().getOutcome()).isEqualTo("REPLACED");
        assertThat(monitorService.findById(original.getId()).getStatus()).isEqualTo(MonitorStatus.UNKNOWN);
        assertThat(monitorService.findRecentChecks(original.getId())).isEmpty();
        assertThat(desk.overview().services().getFirst().hours()).isEmpty();
        monitorService.runCheck(original.getId());
        var old = desk.evidence(desk.overview().recent().getFirst().getId(), 0);
        assertThat(old.recovery()).isNull();
        assertThat(old.outcome()).isEqualTo("REPLACED");
        assertThat(old.checks()).hasSize(1);
        assertThat(old.checks().getFirst().status()).isEqualTo("DOWN");
    }

    @Test
    void failedNotificationsCanRetryWithoutLosingCheckData() {
        var id = create("dev").getId();
        recordingAlertService.unavailable = true;
        stubHttpPingClient.nextResult = PingResult.failure(null, 16, "offline");
        for (int i = 0; i < 3; i++) monitorService.runCheck(id);
        var failed = monitorService.findById(id);
        assertThat(failed.getLastAlertFailureAt()).isNotNull();
        assertThat(failed.getLastNotifiedStatus()).isNull();
        recordingAlertService.unavailable = false;
        monitorService.runCheck(id);
        assertThat(recordingAlertService.failureCount).isOne();
        assertThat(monitorService.findById(id).getLastAlertFailureAt()).isNull();
        assertThat(monitorService.findRecentChecks(id)).hasSize(4);
        recordingAlertService.unavailable = true;
        stubHttpPingClient.nextResult = PingResult.success(200, 10);
        monitorService.runCheck(id);
        recordingAlertService.unavailable = false;
        monitorService.runCheck(id);
        assertThat(recordingAlertService.recoveryCount).isOne();
    }

    @Test
    void incidentEvidenceIsScopedAndResumesAcrossPauseAndRecovery() {
        Long id = create("prod").getId();
        Long other = create("dev").getId();
        monitorService.runCheck(id);
        stubHttpPingClient.nextResult = PingResult.failure(502, 9, "gateway");
        monitorService.runCheck(id);
        monitorService.runCheck(other);
        stubHttpPingClient.nextResult = PingResult.failure(null, 23, "timeout");
        for (int i = 0; i < 25; i++) monitorService.runCheck(id);
        monitorService.pause(id);
        var incident = incidentRepository.findFirstByMonitorIdAndClosedAtIsNull(id).orElseThrow();
        var first = desk.evidence(incident.getId(), 0);
        assertThat(first.checks()).hasSize(25);
        assertThat(first.failures()).isEqualTo(26);
        assertThat(first.checks().getFirst().httpStatus()).isEqualTo(502);
        assertThat(first.checks().getLast().errorMessage()).isEqualTo("timeout");
        assertThat(first.nextAfter()).isEqualTo(first.checks().getLast().id());
        assertThat(first.outcome()).isNull();
        assertThat(first.recovery()).isNull();

        stubHttpPingClient.nextResult = PingResult.success(204, 13);
        monitorService.resume(id);
        monitorService.runCheck(id);
        stubHttpPingClient.nextResult = PingResult.failure(503, 55, "different incident");
        monitorService.runCheck(id);
        var last = desk.evidence(incident.getId(), first.nextAfter());
        assertThat(last.recovery()).isEqualTo(last.checks().getLast());
        assertThat(desk.evidence(incident.getId(), 0).recovery()).isEqualTo(last.recovery());
        assertThat(last.outcome()).isEqualTo("RECOVERED");
        assertThat(last.checks()).hasSize(2);
        assertThat(last.checks().getFirst().errorMessage()).isEqualTo("timeout");
        assertThat(last.checks().getLast().httpStatus()).isEqualTo(204);
        assertThat(last.nextAfter()).isNull();
        assertThat(desk.evidence(incident.getId(), last.checks().getLast().id()).checks()).isEmpty();
        assertThatThrownBy(() -> desk.evidence(incident.getId(), -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> desk.evidence(-1L, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unsupportedTargetsAreRejectedBeforeSaving() {
        assertThatThrownBy(() -> create("not-configured")).isInstanceOf(IllegalArgumentException.class);
        assertThat(monitorRepository.count()).isZero();
    }

    @Test
    void replacingTargetDuringDeliveryDoesNotMarkTheNewServiceAsNotified() {
        Long id = create("old").getId();
        stubHttpPingClient.nextResult = PingResult.failure(503, 5, "unavailable");
        monitorService.runCheck(id);
        monitorService.runCheck(id);
        recordingAlertService.duringFailure = () -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive()).isFalse();
            assertThat(monitorService.findRecentChecks(id)).hasSize(3);
            monitorService.update(id, new UpdateMonitorRequest("새 대상", "https://example.com/new",
                    60, "prod", List.of("ops")));
        };
        monitorService.runCheck(id);
        assertThat(recordingAlertService.failureCount).isOne();
        Monitor replacement = monitorService.findById(id);
        assertThat(replacement.getStatus()).isEqualTo(MonitorStatus.UNKNOWN);
        assertThat(replacement.getLastNotifiedStatus()).isNull();
        assertThat(replacement.getLastNotifiedAt()).isNull();
        assertThat(replacement.getLastAlertFailureAt()).isNull();
    }

    @Test
    void aFailedFirstCheckDoesNotBlockOtherMonitorsLeavingMaintenance() {
        var first = create("dev");
        var second = create("prod");
        monitorService.maintenance(first.getId(), 1, first.getConfigurationChangedAt().toString());
        var last = monitorService.maintenance(second.getId(), 1, second.getConfigurationChangedAt().toString());
        stubHttpPingClient.throwFor = first.getUrl();
        monitorService.restartDue(last.getPausedUntil());
        assertThat(monitorService.findById(first.getId()).isActive()).isTrue();
        assertThat(monitorService.findById(second.getId()).isActive()).isTrue();
        assertThat(monitorService.findRecentChecks(first.getId())).isEmpty();
        assertThat(monitorService.findRecentChecks(second.getId())).hasSize(1);
    }

    @Test
    void timedPauseKeepsIncidentOpenAndRestartsOnceAtTheBoundary() {
        var m = create("prod");
        Long id = m.getId();
        stubHttpPingClient.nextResult = PingResult.failure(503, 7, "maintenance");
        for (int i = 0; i < 3; i++) monitorService.runCheck(id);
        var incident = desk.overview().open().getFirst();
        var paused = monitorService.maintenance(id, 30, m.getConfigurationChangedAt().toString());
        var end = paused.getPausedUntil();
        assertThat(end).isEqualTo(paused.getPausedAt().plusSeconds(1800));
        assertThat(desk.overview().services().getFirst().monitor().pausedUntil()).isEqualTo(end);
        monitorService.restartDue(end.minusNanos(1000));
        assertThatThrownBy(() -> monitorService.runCheck(id)).isInstanceOf(IllegalStateException.class);
        assertThat(monitorService.findRecentChecks(id)).hasSize(3);
        assertThat(desk.overview().open().getFirst().getId()).isEqualTo(incident.getId());
        assertThat(recordingAlertService.recoveryCount).isZero();
        stubHttpPingClient.nextResult = PingResult.success(204, 5);
        monitorService.restartDue(end);
        monitorService.restartDue(end);
        var resumed = monitorService.findById(id);
        assertThat(resumed.isActive()).isTrue();
        assertThat(resumed.getPausedUntil()).isNull();
        assertThat(monitorService.findRecentChecks(id)).hasSize(4);
        assertThat(desk.overview().recent().getFirst().getOutcome()).isEqualTo("RECOVERED");
        assertThat(recordingAlertService.recoveryCount).isOne();
    }

    @Test
    void extensionManualResumeAndIndefinitePausesRespectRevisions() {
        var m = create("dev");
        var id = m.getId();
        String original = m.getConfigurationChangedAt().toString();
        var first = monitorService.maintenance(id, 1, original);
        var stale = first.getConfigurationChangedAt().toString();
        var later = monitorService.maintenance(id, 1440, stale);
        assertThat(later.getPausedAt()).isEqualTo(first.getPausedAt());
        assertThatThrownBy(() -> monitorService.resume(id, stale)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> monitorService.pause(id, stale)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> monitorService.maintenance(id, 1, original)).isInstanceOf(IllegalStateException.class);
        monitorService.restartDue(first.getPausedUntil());
        assertThat(monitorService.findById(id).isActive()).isFalse();
        var forever = monitorService.pause(id, later.getConfigurationChangedAt().toString());
        assertThat(forever.getPausedUntil()).isNull();
        monitorService.restartDue(later.getPausedUntil());
        assertThat(monitorService.findRecentChecks(id)).isEmpty();
        var timed = monitorService.maintenance(id, 5, forever.getConfigurationChangedAt().toString());
        monitorService.resume(id, timed.getConfigurationChangedAt().toString());
        monitorService.restartDue(timed.getPausedUntil());
        assertThat(monitorService.findRecentChecks(id)).hasSize(1);
    }

    @Test
    void replacementDoesNotInheritATimedRestart() {
        var m = create("old");
        var timed = monitorService.maintenance(m.getId(), 20, m.getConfigurationChangedAt().toString());
        var request = new UpdateMonitorRequest("새 대상", "https://example.com/new", 90, "dev", List.of());
        var replaced = monitorService.update(m.getId(), request, timed.getConfigurationChangedAt().toString());
        monitorService.restartDue(timed.getPausedUntil());
        assertThat(replaced.getPausedUntil()).isNull();
        assertThat(monitorService.findById(m.getId()).isActive()).isFalse();
        assertThat(monitorService.findRecentChecks(m.getId())).isEmpty();
    }

    @Test
    void aFailedRestartDoesNotDelayOtherMonitorsOrWaitForALongInterval() {
        var first = create("dev");
        var second = create("prod");
        monitorService.runCheck(first.getId());
        monitorService.maintenance(first.getId(), 1, first.getConfigurationChangedAt().toString());
        var end = monitorService.maintenance(second.getId(), 2, second.getConfigurationChangedAt().toString());
        stubHttpPingClient.throwFor = first.getUrl();
        monitorService.restartDue(end.getPausedUntil());
        assertThat(monitorService.findRecentChecks(second.getId())).hasSize(1);
        stubHttpPingClient.throwFor = null;
        monitorService.runScheduledChecks();
        assertThat(monitorService.findRecentChecks(first.getId())).hasSize(2);
        assertThat(monitorService.findRecentChecks(second.getId())).hasSize(1);
    }

    @TestConfiguration
    static class TestConfig {
        // Use the normal service, with the scheduler driven synchronously by each test.
        @Bean
        @org.springframework.context.annotation.Primary
        CheckSchedule scheduleForTest() {
            return new CheckSchedule(true);
        }

        @Bean
        @org.springframework.context.annotation.Primary
        StubHttpPingClient httpPingClient() {
            return new StubHttpPingClient();
        }

        @Bean
        @org.springframework.context.annotation.Primary
        AlertProperties alertProperties() {
            AlertProperties properties = new AlertProperties();
            properties.setEnabled(true);
            properties.setFailureThreshold(3);
            properties.setAppBaseUrl("http://localhost:8080");
            return properties;
        }

        @Bean
        @org.springframework.context.annotation.Primary
        RecordingAlertService monitorAlertService() {
            return new RecordingAlertService();
        }
    }

    static class StubHttpPingClient implements HttpPingClient {
        private Runnable duringCheck;
        private String throwFor;
        private PingResult nextResult = PingResult.success(200, 42L);

        @Override
        public PingResult ping(String url) {
            if (url.equals(throwFor)) throw new IllegalStateException("Unavailable");
            if (duringCheck != null) duringCheck.run();
            return nextResult;
        }
    }

    static class RecordingAlertService implements MonitorAlertService {
        private boolean unavailable;
        private Runnable duringFailure;
        private int failureCount;
        private int recoveryCount;

        @Override
        public void notifyFailure(Monitor monitor) {
            if (duringFailure != null) duringFailure.run();
            if (unavailable) throw new IllegalStateException();
            failureCount++;
        }

        @Override
        public void notifyRecovery(Monitor monitor) {
            if (unavailable) throw new IllegalStateException();
            recoveryCount++;
        }
    }
}
