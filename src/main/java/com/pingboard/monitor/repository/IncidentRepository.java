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
    // Statistics, pages and export cover the same dates and literal search.
    String ARCHIVE_SCOPE = """
         from Incident i where i.closedAt >= :start and i.closedAt < :until
            and (:missing = false or i.note is null or trim(i.note) = '')
            and (:outcome = '' or i.outcome = :outcome)
            and (:needle = '' or locate(:needle, lower(i.monitorName)) > 0
                or locate(:needle, lower(i.environment)) > 0
                or locate(:needle, lower(i.reason)) > 0 or locate(:needle, lower(i.note)) > 0)
        """;

    interface ArchiveSummary {
        long getTotal();
        long getRecovered();
        long getReplaced();
        long getMissingNotes();
        Double getRecoverySeconds();
    }

    @Query("""
        select count(i) as total,
          count(case when i.outcome='RECOVERED' then 1 end) as recovered,
          count(case when i.outcome='REPLACED' then 1 end) as replaced,
          count(case when i.note is null or trim(i.note)='' then 1 end) as missingNotes,
          avg(case when i.outcome='RECOVERED' and i.closedAt >= i.openedAt
            then extract(epoch from i.closedAt) - extract(epoch from i.openedAt) end) as recoverySeconds
        """ + ARCHIVE_SCOPE)
    ArchiveSummary summarize(@Param("start") Instant start, @Param("until") Instant until,
                             @Param("outcome") String outcome, @Param("needle") String needle,
                             @Param("missing") boolean missing);

    // A second key keeps simultaneous closures in the same order across pages.
    @Query("select i " + ARCHIVE_SCOPE + """
            and (i.closedAt < :boundary or (i.closedAt = :boundary and i.id < :cursor))
        order by i.closedAt desc, i.id desc
        """)
    List<Incident> archive(@Param("start") Instant start, @Param("until") Instant until,
                           @Param("boundary") Instant boundary, @Param("cursor") long cursor,
                           @Param("outcome") String outcome, @Param("needle") String needle,
                           @Param("missing") boolean missing, Pageable limit);

    List<Incident> findTop20ByMonitorIdOrderByOpenedAtDesc(Long monitorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Incident i where i.id = :id")
    Optional<Incident> lockById(@Param("id") Long id);
}
