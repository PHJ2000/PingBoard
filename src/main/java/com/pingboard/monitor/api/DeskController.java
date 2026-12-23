package com.pingboard.monitor.api;

import com.pingboard.monitor.domain.Incident;
import com.pingboard.monitor.service.DeskService;
import com.pingboard.monitor.service.IncidentArchive;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/desk")
@RequiredArgsConstructor
public class DeskController {
    private final DeskService desk;
    private final IncidentArchive archive;

    @PostMapping("/incidents/archive")
    public IncidentArchive.Result history(@Valid @RequestBody IncidentArchive.Filter filter,
                                          @RequestParam(defaultValue = "false") boolean export) {
        return archive.search(filter, export);
    }

    @GetMapping
    public DeskService.Desk overview() {
        return desk.overview();
    }

    @GetMapping("/incidents/{id}/checks")
    public DeskService.Evidence evidence(@PathVariable Long id, @RequestParam(defaultValue = "0") long after) {
        return desk.evidence(id, after);
    }

    @PostMapping("/incidents/{id}/acknowledge")
    public Incident acknowledge(@PathVariable Long id, Principal operator) {
        return desk.acknowledge(id, operator.getName());
    }

    public record Note(@NotBlank @Size(max = 1500) String text, Instant expectedTime) {}

    @PutMapping("/incidents/{id}/note")
    public Incident handoff(@PathVariable Long id, @Valid @RequestBody Note note, Principal operator) {
        return desk.handoff(id, note.text(), note.expectedTime(), operator.getName());
    }
}
