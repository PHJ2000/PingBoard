package com.pingboard.monitor.repository;

import com.pingboard.monitor.domain.Incident;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long> {
    Optional<Incident> findFirstByMonitorIdAndClosedAtIsNull(Long monitorId);

    List<Incident> findAllByClosedAtIsNullOrderByOpenedAtDesc();
    List<Incident> findTop100ByClosedAtGreaterThanEqualOrderByClosedAtDesc(Instant since);
    List<Incident> findTop20ByMonitorIdOrderByOpenedAtDesc(Long monitorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Incident i where i.id = :id")
    Optional<Incident> lockById(@Param("id") Long id);
}
