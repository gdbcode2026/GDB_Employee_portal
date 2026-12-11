package com.growdigitalbridge.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The seeded accounts of the local realm hold exactly the attendance permissions documented in RBAC.md. */
class RealmPermissionTest {

    private static final Set<String> SELF = Set.of("attendance.read.self", "attendance.create.self", "attendance.regularize.self");

    private static JsonNode realm() throws IOException {
        return new ObjectMapper().readTree(Path.of("..", "..", "infrastructure", "docker", "keycloak", "import", "gdb-realm.json").toFile());
    }

    private static Set<String> attendancePermissions(String username) throws IOException {
        for (JsonNode user : realm().get("users")) {
            if (username.equals(user.get("username").asText())) {
                Set<String> permissions = new HashSet<>();
                user.get("clientRoles").get("gdb-employee-portal").forEach(role -> {
                    if (role.asText().startsWith("attendance.")) {
                        permissions.add(role.asText());
                    }
                });
                return permissions;
            }
        }
        throw new AssertionError("No seeded user " + username);
    }

    private static Set<String> selfAnd(String... extra) {
        Set<String> permissions = new HashSet<>(SELF);
        permissions.addAll(Set.of(extra));
        return permissions;
    }

    @Test
    void everyRoleHoldsExactlyItsAttendancePermissions() throws IOException {
        assertThat(attendancePermissions("employee.test")).isEqualTo(SELF);
        assertThat(attendancePermissions("finance.test")).isEqualTo(SELF);
        assertThat(attendancePermissions("admin.test")).isEqualTo(SELF);
        assertThat(attendancePermissions("manager.test")).isEqualTo(selfAnd(
                "attendance.read.team", "attendance.finalize.team", "attendance.regularize.approve.team"));
        assertThat(attendancePermissions("hr.test")).isEqualTo(selfAnd(
                "attendance.read.all", "attendance.regularize.approve.all", "attendance.finalize.all"));
        assertThat(attendancePermissions("superadmin.test")).isEqualTo(selfAnd(
                "attendance.read.team", "attendance.read.all", "attendance.finalize.team", "attendance.finalize.all",
                "attendance.override.all", "attendance.regularize.approve.team", "attendance.regularize.approve.all"));
    }

    @Test
    void policyManagementIsReservedAndGrantedToNobody() throws IOException {
        Set<String> defined = new HashSet<>();
        realm().get("roles").get("client").get("gdb-employee-portal").forEach(role -> defined.add(role.get("name").asText()));
        assertThat(defined).contains("attendance.finalize.all", "attendance.override.all", "attendance.policy.manage");
        for (JsonNode user : realm().get("users")) {
            assertThat(user.toString()).doesNotContain("attendance.policy.manage");
        }
    }
}
