package com.growdigitalbridge.project.repository;

import com.growdigitalbridge.project.domain.Project;
import com.growdigitalbridge.project.domain.ProjectStatus;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    boolean existsByCode(String code);

    boolean existsByCodeAndIdNot(String code, UUID id);

    /**
     * Whether a project already uses {@code code}, ignoring letter case and surrounding spaces:
     * the same comparison as the {@code uq_projects_code_normalized} index.
     */
    @Query("select case when count(p) > 0 then true else false end from Project p where lower(trim(p.code)) = lower(:code)")
    boolean existsByNormalizedCode(@Param("code") String code);

    /**
     * Prepares user-supplied search text so that the {@code like} predicates below match it
     * literally: {@code %} and {@code _} lose their wildcard meaning. {@code !} is the escape
     * character, which leaves backslashes as ordinary characters.
     */
    static String literalSearchText(String text) {
        return text == null ? null : text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /*
     * {@code cast(:query as string)} appears in every occurrence of {@code :query}, the same fix
     * as Employee Service's {@code EmployeeRepository}. Without it PostgreSQL has no type for the
     * parameter when no {@code query} is supplied and resolves it as {@code bytea}, so every
     * unfiltered project listing failed with "function lower(bytea) does not exist".
     * {@code :status} is compared directly with the enum attribute and needs no cast.
     * {@code query} must already have been passed through {@link #literalSearchText}.
     */
    @Query("""
            select p from Project p
            where p.id in :projectIds
              and (:status is null or p.status = :status)
              and (cast(:query as string) is null
                   or lower(p.name) like lower(concat('%', cast(:query as string), '%')) escape '!'
                   or lower(p.code) like lower(concat('%', cast(:query as string), '%')) escape '!')
            """)
    Page<Project> searchWithinScope(@Param("projectIds") Collection<UUID> projectIds, @Param("status") ProjectStatus status,
                                     @Param("query") String query, Pageable pageable);

    @Query("""
            select p from Project p
            where (:status is null or p.status = :status)
              and (cast(:query as string) is null
                   or lower(p.name) like lower(concat('%', cast(:query as string), '%')) escape '!'
                   or lower(p.code) like lower(concat('%', cast(:query as string), '%')) escape '!')
            """)
    Page<Project> searchAll(@Param("status") ProjectStatus status, @Param("query") String query, Pageable pageable);
}
