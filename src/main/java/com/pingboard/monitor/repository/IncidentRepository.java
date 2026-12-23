package com.pingboard.monitor.repository;

import com.pingboard.monitor.domain.Incident;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long> {
    Optional<Incident> findFirstByMonitorIdAndClosedAtIsNull(Long monitorId);

    // Writers take the monitor lock first. An operator editing a note only
    // locks this row, so the next check sees the committed handoff.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Incident i where i.monitorId = :id and i.closedAt is null")
    Optional<Incident> lockOpenByMonitorId(@Param("id") Long id);

    List<Incident> findAllByClosedAtIsNullOrderByOpenedAtDesc();
    List<Incident> findTop100ByClosedAtGreaterThanEqualOrderByClosedAtDesc(Instant since);
    // A second key keeps simultaneous closures in the same order across pages.
    @Query("""
        select i from Incident i where i.closedAt >= :start and i.closedAt < :until
            and (i.closedAt < :boundary or (i.closedAt = :boundary and i.id < :cursor))
            and (:outcome = '' or i.outcome = :outcome)
            and (:needle = '' or locate(:needle, lower(i.monitorName)) > 0
                or locate(:needle, lower(i.environment)) > 0
                or locate(:needle, lower(i.reason)) > 0 or locate(:needle, lower(i.note)) > 0)
        order by i.closedAt desc, i.id desc
        """)
    List<Incident> archive(@Param("start") Instant start, @Param("until") Instant until,
                           @Param("boundary") Instant boundary, @Param("cursor") long cursor,
                           @Param("outcome") String outcome, @Param("needle") String needle, Pageable limit);

    List<Incident> findTop20ByMonitorIdOrderByOpenedAtDesc(Long monitorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Incident i where i.id = :id")
    Optional<Incident> lockById(@Param("id") Long id);
}
