package com.pingboard.monitor.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public record CheckSchedule(@Value("${pingboard.checker.scheduled:true}") boolean enabled) {}
