package com.growdigitalbridge.leave.service;

import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.RequesterTier;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Who may decide a leave request. Pure rules, no I/O, so every route can be unit tested:
 * <ol>
 *   <li>Nobody decides their own request - not HR, not a Super Admin.</li>
 *   <li>A Super Admin's request is decided by another Super Admin.</li>
 *   <li>An HR request is decided by another HR approver or a Super Admin.</li>
 *   <li>Any other request is decided by the requester's direct reporting manager (a skip-level
 *       manager cannot), or by HR / Super Admin, who keep organization-wide approval.</li>
 * </ol>
 */
public final class ApprovalPolicy {

    public static final String ROLE_HR = "HR";
    public static final String ROLE_SUPER_ADMIN = "SUPER_ADMIN";

    public enum Verdict { ALLOWED, SELF, NOT_ELIGIBLE }

    /** The person trying to decide: their employee id, leave approval authorities and token roles. */
    public record Approver(UUID employeeRef, boolean approveAll, boolean approveTeam, Set<String> roles) { }

    private ApprovalPolicy() { }

    public static RequesterTier tierOf(Collection<String> roles) {
        if (roles.contains(ROLE_SUPER_ADMIN)) {
            return RequesterTier.SUPER_ADMIN;
        }
        if (roles.contains(ROLE_HR)) {
            return RequesterTier.HR;
        }
        return RequesterTier.STANDARD;
    }

    /** Requests created before tiers existed have no tier and keep the standard route. */
    public static RequesterTier tierOrStandard(RequesterTier stored) {
        return stored == null ? RequesterTier.STANDARD : stored;
    }

    public static EscalationStatus escalationFor(RequesterTier tier, Optional<UUID> directManager) {
        return switch (tier) {
            case SUPER_ADMIN -> EscalationStatus.AWAITING_ANOTHER_SUPER_ADMIN;
            case HR -> EscalationStatus.AWAITING_PEER_APPROVER;
            case STANDARD -> directManager.isPresent() ? EscalationStatus.NONE : EscalationStatus.NO_DIRECT_MANAGER;
        };
    }

    /**
     * @param directManagerOfRequester looked up only when needed (it is a call to Organization Service)
     */
    public static Verdict evaluate(Approver approver, UUID requesterRef, RequesterTier requesterTier,
                                    Supplier<Optional<UUID>> directManagerOfRequester) {
        if (approver.employeeRef() == null) {
            return Verdict.NOT_ELIGIBLE;
        }
        if (approver.employeeRef().equals(requesterRef)) {
            return Verdict.SELF;
        }
        return switch (tierOrStandard(requesterTier)) {
            case SUPER_ADMIN -> approver.approveAll() && approver.roles().contains(ROLE_SUPER_ADMIN)
                    ? Verdict.ALLOWED : Verdict.NOT_ELIGIBLE;
            case HR -> approver.approveAll() && (approver.roles().contains(ROLE_HR) || approver.roles().contains(ROLE_SUPER_ADMIN))
                    ? Verdict.ALLOWED : Verdict.NOT_ELIGIBLE;
            case STANDARD -> {
                if (approver.approveAll()) {
                    yield Verdict.ALLOWED;
                }
                boolean isDirectManager = approver.approveTeam()
                        && directManagerOfRequester.get().map(approver.employeeRef()::equals).orElse(false);
                yield isDirectManager ? Verdict.ALLOWED : Verdict.NOT_ELIGIBLE;
            }
        };
    }
}
