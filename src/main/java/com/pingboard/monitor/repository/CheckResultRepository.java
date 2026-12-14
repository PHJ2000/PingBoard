package com.pingboard.monitor.repository;

import com.pingboard.monitor.domain.CheckResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.pingboard.monitor.domain.MonitorStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CheckResultRepository extends JpaRepository<CheckResult, Long> {
    List<CheckResult> findTop20ByMonitorIdOrderByCheckedAtDesc(Long monitorId);

    Optional<CheckResult> findFirstByMonitorIdAndCheckedAtAndStatus(Long monitorId, Instant checkedAt,
                                                                    MonitorStatus status);

    // A successful recovery and the incident close share one timestamp. Use the
    // actual observations rather than reconstructing checks from the interval.
    @Query("""
            select c from CheckResult c
             where c.monitor.id = :monitor and c.id > :after
               and c.checkedAt >= :started and c.checkedAt <= :until
               and (c.status = com.pingboard.monitor.domain.MonitorStatus.DOWN
                    or (:recovered = true and c.checkedAt = :until
                        and c.status = com.pingboard.monitor.domain.MonitorStatus.UP))
             order by c.id
            """)
    List<CheckResult> incidentChecks(@Param("monitor") Long monitor, @Param("after") long after,
                                    @Param("started") Instant started, @Param("until") Instant until,
                                    @Param("recovered") boolean recovered, Pageable page);

    // Aggregate before loading. The response costs at most 24 rows per service,
    // independent of the check interval. Epoch arithmetic also avoids DST shifts.
    @Query(value = """
            select c.monitor_id, floor((extract(epoch from c.checked_at) - :origin) / 3600.0) as slot,
                   count(*), sum(case when c.status = 'UP' then 1 else 0 end)
              from check_results c join monitors m on m.id = c.monitor_id
             where c.checked_at >= :since and c.checked_at < :until
               and (m.target_changed_at is null or c.checked_at >= m.target_changed_at)
             group by c.monitor_id, slot
             order by c.monitor_id, slot
            """, nativeQuery = true)
    List<Object[]> buckets(@Param("since") Instant since, @Param("until") Instant until,
                           @Param("origin") long origin);
}
