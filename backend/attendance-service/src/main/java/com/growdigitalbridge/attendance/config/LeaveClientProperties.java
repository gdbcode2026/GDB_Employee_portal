package com.growdigitalbridge.attendance.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gdb.clients.leave-service")
public record LeaveClientProperties(String baseUrl) { }
