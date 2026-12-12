package com.pingboard.monitor.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;

public record UpdateMonitorRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 500) @Pattern(regexp = "https?://.+", message = "url must start with http:// or https://") String url,
        @NotNull @Min(30) @Max(3600) Integer intervalSeconds,
        @NotBlank @Size(max = 30) String environment,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags
) {
}
