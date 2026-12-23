package com.pingboard.monitor.service;

import com.pingboard.monitor.domain.Incident;
import com.pingboard.monitor.repository.IncidentRepository;
import jakarta.validation.constraints.*;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class IncidentArchive {
    private static final int PAGE_SIZE = 25;
    private static final int MAX_EXPORT = 2000;
    private final IncidentRepository incidents;

    public record Filter(@NotNull LocalDate from, @NotNull LocalDate to,
                         @NotBlank @Size(max = 80) String zone,
                         @NotNull @Size(max = 100) String query,
                         @NotNull @Pattern(regexp = "|RECOVERED|REPLACED") String outcome,
                         @Positive Long before, Boolean missingNote) {}
    public record Summary(long total, long recovered, long replaced, long missingNotes, Double recoverySeconds) {}
    public record Result(List<Incident> incidents, Long nextBefore, Summary summary) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result search(Filter filter, boolean export) {
        if (filter.from().getYear() < 1 || filter.to().getYear() > 9999 || filter.to().isBefore(filter.from())
                || ChronoUnit.DAYS.between(filter.from(), filter.to()) >= 93) {
            throw new IllegalArgumentException("종료일 범위를 1~93일로 지정하세요.");
        }
        ZoneId zone;
        try {
            zone = ZoneId.of(filter.zone());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("시간대를 확인하세요.");
        }
        // The following midnight is exclusive. A local date may span 23 or 25 hours.
        var start = filter.from().atStartOfDay(zone).toInstant();
        var until = filter.to().plusDays(1).atStartOfDay(zone).toInstant();
        var boundary = until;
        long cursor = 0;
        if (filter.before() != null) {
            if (export) throw new IllegalArgumentException("내보낼 때는 페이지 번호를 빼세요.");
            cursor = filter.before();
            boundary = incidents.findById(cursor).map(Incident::getClosedAt)
                    .filter(t -> !t.isBefore(start) && t.isBefore(until))
                    .orElseThrow(() -> new IllegalArgumentException("조건을 다시 확인하고 처음부터 검색하세요."));
        }
        int limit = export ? MAX_EXPORT : PAGE_SIZE;
        String query = filter.query().strip().toLowerCase(Locale.ROOT);
        boolean missing = Boolean.TRUE.equals(filter.missingNote());
        var totals = incidents.summarize(start, until, filter.outcome(), query, missing);
        var summary = new Summary(totals.getTotal(), totals.getRecovered(), totals.getReplaced(),
                totals.getMissingNotes(), totals.getRecoverySeconds());
        if (export && summary.total() > MAX_EXPORT)
            throw new IllegalArgumentException("2,000건을 넘었습니다. 기간이나 검색 범위를 줄이세요.");
        var matches = incidents.archive(start, until, boundary, cursor, filter.outcome(), query,
                missing, PageRequest.of(0, limit + 1));
        if (matches.size() <= limit) return new Result(matches, null, summary);
        if (export) throw new IllegalArgumentException("2,000건을 넘었습니다. 기간이나 검색 범위를 줄이세요.");
        var page = matches.subList(0, limit);
        return new Result(page, page.getLast().getId(), summary);
    }
}
