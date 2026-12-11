package com.growdigitalbridge.leave.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Base URL of the Attendance Service, called directly (not via the gateway) to check approved work from home. */
@ConfigurationProperties(prefix = "gdb.clients.attendance-service")
public record AttendanceClientProperties(String baseUrl) { }
