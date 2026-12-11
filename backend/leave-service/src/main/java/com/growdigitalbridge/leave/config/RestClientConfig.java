package com.growdigitalbridge.leave.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {

    @Bean
    RestClient organizationRestClient(OrganizationClientProperties properties) {
        return RestClient.builder().baseUrl(properties.baseUrl()).build();
    }

    @Bean
    RestClient attendanceRestClient(AttendanceClientProperties properties) {
        // short timeouts: this check must never hold up a leave request for long
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(4000);
        return RestClient.builder().baseUrl(properties.baseUrl()).requestFactory(factory).build();
    }

    @Bean
    RestClient employeeRestClient(EmployeeClientProperties properties) {
        return RestClient.builder().baseUrl(properties.baseUrl()).build();
    }
}
