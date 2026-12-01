package com.growdigitalbridge.project.api.dto;

import com.growdigitalbridge.project.domain.ProjectStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class ProjectDtos {

    private ProjectDtos() { }

    public record CreateRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 160) String name) {

        /** Surrounding whitespace is never part of a code, so validation and storage see the trimmed value. */
        public CreateRequest {
            code = code == null ? null : code.strip();
        }
    }

    /** Partial update: a null field is unchanged, but a supplied name must not be blank. */
    public record UpdateRequest(
            @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 160) String name,
            ProjectStatus status) { }

    public record Response(UUID id, String code, String name, UUID ownerRef, ProjectStatus status,
                            Instant createdAt, Instant updatedAt) { }
}
