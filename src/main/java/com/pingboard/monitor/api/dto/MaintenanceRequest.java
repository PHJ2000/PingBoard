package com.pingboard.monitor.api.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record MaintenanceRequest(
        @NotNull @Digits(integer = 4, fraction = 0) @Min(1) @Max(1440) BigDecimal minutes
) {}
