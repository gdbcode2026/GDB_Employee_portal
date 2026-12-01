package com.growdigitalbridge.audit;
import com.growdigitalbridge.audit.config.AuditOidcProperties;
import org.springframework.boot.SpringApplication; import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
@SpringBootApplication @EnableConfigurationProperties(AuditOidcProperties.class) public class AuditApplication { public static void main(String[] args) { SpringApplication.run(AuditApplication.class, args); } }
