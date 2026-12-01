package com.growdigitalbridge.project;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The V2 migration against data created under V1. Each test uses its own schema in the
 * throwaway test database.
 */
class ProjectCodeMigrationTest extends AbstractProjectApiTest {

    private Flyway flyway(String schema, String target) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private String versionOneSchemaWithCodes(String... codes) {
        String schema = "migration_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        flyway(schema, "1").migrate();
        for (String code : codes) {
            jdbc.update("insert into " + schema + ".projects (id, code, name, owner_ref) values (?, ?, 'p', ?)",
                    UUID.randomUUID(), code, UUID.randomUUID());
        }
        return schema;
    }

    private List<String> codes(String schema) {
        return jdbc.queryForList("select code from " + schema + ".projects", String.class);
    }

    private List<String> appliedVersions(String schema) {
        return jdbc.queryForList("select version from " + schema
                + ".flyway_schema_history where success and version is not null order by installed_rank", String.class);
    }

    @Test
    void theMigrationRefusesConflictingCodesAndChangesNothing() {
        for (String[] conflict : List.of(new String[] {"ABC", "abc"}, new String[] {"ABC", "  abc  "})) {
            String schema = versionOneSchemaWithCodes(conflict[0], conflict[1], "OTHER");

            assertThatThrownBy(() -> flyway(schema, "latest").migrate())
                    .isInstanceOf(FlywayException.class)
                    .hasMessageContaining("uq_projects_code_normalized");

            assertThat(codes(schema)).containsExactlyInAnyOrder(conflict[0], conflict[1], "OTHER");
            assertThat(appliedVersions(schema)).containsExactly("1");
        }
    }

    @Test
    void theMigrationKeepsExistingNonConflictingCodesExactlyAsTheyWere() {
        String schema = versionOneSchemaWithCodes("SMK-32802", "  Padded  ", "mixedCase");

        flyway(schema, "latest").migrate();

        assertThat(appliedVersions(schema)).containsExactly("1", "2");
        assertThat(codes(schema)).containsExactlyInAnyOrder("SMK-32802", "  Padded  ", "mixedCase");
        assertThatThrownBy(() -> jdbc.update("insert into " + schema
                + ".projects (id, code, name, owner_ref) values (?, 'smk-32802', 'p', ?)", UUID.randomUUID(), UUID.randomUUID()))
                .hasMessageContaining("uq_projects_code_normalized");
    }
}
