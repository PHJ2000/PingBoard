package com.pingboard.monitor.repository;

import com.pingboard.monitor.domain.Monitor;
import com.pingboard.monitor.domain.MonitorStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MonitorRepository extends JpaRepository<Monitor, Long> {

    long countByActiveTrue();
    long countByActiveTrueAndStatus(MonitorStatus status);

    List<Monitor> findAllByEnvironmentIgnoreCaseOrderByIdAsc(String environment);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Monitor m where m.id = :id")
    Optional<Monitor> lockById(@Param("id") Long id);

    @Query("select m.id from Monitor m where m.active = true order by m.id")
    List<Long> activeIds();

    @Query("select m.id from Monitor m where m.active = false and m.pausedUntil <= :now order by m.pausedUntil, m.id")
    List<Long> dueForRestart(@Param("now") Instant now);
}
