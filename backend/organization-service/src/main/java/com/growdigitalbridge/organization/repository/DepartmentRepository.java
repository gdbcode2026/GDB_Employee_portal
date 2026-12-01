package com.growdigitalbridge.organization.repository;

import com.growdigitalbridge.organization.domain.Department;
import com.growdigitalbridge.organization.domain.DepartmentStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DepartmentRepository extends JpaRepository<Department, UUID> {

    boolean existsByCode(String code);

    boolean existsByCodeAndIdNot(String code, UUID id);

    List<Department> findByStatusOrderByNameAsc(DepartmentStatus status);

    /**
     * {@code cast(:query as string)} appears in every occurrence of {@code :query}, including
     * the standalone {@code is null} check - not a behavior change, purely a PostgreSQL
     * parameter-typing fix (same pattern already applied to {@code EmployeeRepository}'s/{@code
     * ExpenseClaimRepository}'s own string-query parameters). Without it, Postgres's extended
     * query protocol has no type context for a lone {@code :query is null} occurrence and has
     * been observed to resolve the untyped parameter as {@code bytea} inside {@code concat(...)},
     * producing "function lower(bytea) does not exist" for real callers that omit a filter -
     * i.e. every plain {@code GET /organization/departments} call today. The cast forces a
     * single, consistent, correct type for the parameter across all of its uses regardless of
     * whether the bound value is null.
     *
     * {@code :status} is deliberately left uncast: it is compared directly against {@code
     * d.status} (an {@code EnumType.STRING}-mapped attribute of the same Java enum type), which
     * is the one usage pattern Hibernate resolves unambiguously on its own - confirmed empirically
     * that wrapping it in {@code cast(:status as string)} instead makes Hibernate bind the
     * parameter by ordinal ({@code TINYINT}), so a real status value would then never match the
     * string-valued column. The original crash was never reproducible with {@code :status}
     * alone (only {@code lower(bytea)}, which only ever involves {@code :query}), so {@code
     * :status}'s existing, already-correct handling is left untouched.
     */
    @Query("""
            select d from Department d
            where (:status is null or d.status = :status)
              and (cast(:query as string) is null or lower(d.name) like lower(concat('%', cast(:query as string), '%'))
                                   or lower(d.code) like lower(concat('%', cast(:query as string), '%')))
            """)
    Page<Department> search(@Param("status") DepartmentStatus status, @Param("query") String query, Pageable pageable);
}
