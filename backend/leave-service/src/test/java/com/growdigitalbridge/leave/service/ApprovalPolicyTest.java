package com.growdigitalbridge.leave.service;

import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.RequesterTier;
import com.growdigitalbridge.leave.service.ApprovalPolicy.Approver;
import com.growdigitalbridge.leave.service.ApprovalPolicy.Verdict;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Every approval route of the GDB leave rules, with no database or network. */
class ApprovalPolicyTest {

    private final UUID requester = UUID.randomUUID();
    private final UUID directManager = UUID.randomUUID();
    private final UUID skipLevelManager = UUID.randomUUID();
    private final UUID otherHr = UUID.randomUUID();
    private final UUID otherSuperAdmin = UUID.randomUUID();

    private static Approver manager(UUID id) { return new Approver(id, false, true, Set.of("MANAGER")); }
    private static Approver hr(UUID id) { return new Approver(id, true, false, Set.of("HR")); }
    private static Approver superAdmin(UUID id) { return new Approver(id, true, true, Set.of("SUPER_ADMIN")); }

    private Verdict decide(Approver approver, RequesterTier tier) {
        return ApprovalPolicy.evaluate(approver, requester, tier, () -> Optional.of(directManager));
    }

    // ---- self approval: nobody, whatever their authority ----

    @Test
    void nobodyCanDecideTheirOwnRequestWhateverTheirAuthority() {
        for (RequesterTier tier : RequesterTier.values()) {
            assertThat(decide(manager(requester), tier)).as("manager, %s request", tier).isEqualTo(Verdict.SELF);
            assertThat(decide(hr(requester), tier)).as("HR, %s request", tier).isEqualTo(Verdict.SELF);
            assertThat(decide(superAdmin(requester), tier)).as("super admin, %s request", tier).isEqualTo(Verdict.SELF);
        }
    }

    // ---- employees and managers (standard route) ----

    @Test
    void onlyTheDirectManagerCanDecideAStandardRequest_notASkipLevelManager() {
        assertThat(decide(manager(directManager), RequesterTier.STANDARD)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(manager(skipLevelManager), RequesterTier.STANDARD)).isEqualTo(Verdict.NOT_ELIGIBLE);
    }

    @Test
    void aManagersOwnLeaveIsDecidedByTheirDirectManager() {
        // the "next-level manager" is simply the manager's own direct manager
        assertThat(decide(manager(directManager), RequesterTier.STANDARD)).isEqualTo(Verdict.ALLOWED);
    }

    @Test
    void hrAndSuperAdminKeepOrganizationWideApprovalOfStandardRequests() {
        assertThat(decide(hr(otherHr), RequesterTier.STANDARD)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(superAdmin(otherSuperAdmin), RequesterTier.STANDARD)).isEqualTo(Verdict.ALLOWED);
    }

    @Test
    void legacyRequestsWithNoStoredTierFollowTheStandardRoute() {
        assertThat(decide(manager(directManager), null)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(manager(skipLevelManager), null)).isEqualTo(Verdict.NOT_ELIGIBLE);
        assertThat(ApprovalPolicy.tierOrStandard(null)).isEqualTo(RequesterTier.STANDARD);
    }

    @Test
    void aManagerWithoutTeamApprovalAuthorityCannotDecideEvenAsDirectManager() {
        assertThat(decide(new Approver(directManager, false, false, Set.of()), RequesterTier.STANDARD)).isEqualTo(Verdict.NOT_ELIGIBLE);
    }

    @Test
    void whenOrganizationHasNoDirectManagerNoManagerCanDecide_onlyHr() {
        Optional<UUID> none = Optional.empty();
        assertThat(ApprovalPolicy.evaluate(manager(directManager), requester, RequesterTier.STANDARD, () -> none)).isEqualTo(Verdict.NOT_ELIGIBLE);
        assertThat(ApprovalPolicy.evaluate(hr(otherHr), requester, RequesterTier.STANDARD, () -> none)).isEqualTo(Verdict.ALLOWED);
    }

    // ---- HR requests ----

    @Test
    void anHrRequestIsDecidedByAnotherHrApproverOrASuperAdmin_notByAManager() {
        assertThat(decide(hr(otherHr), RequesterTier.HR)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(superAdmin(otherSuperAdmin), RequesterTier.HR)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(manager(directManager), RequesterTier.HR)).isEqualTo(Verdict.NOT_ELIGIBLE);
        assertThat(decide(new Approver(UUID.randomUUID(), true, false, Set.of()), RequesterTier.HR)).as("approve.all without the HR role").isEqualTo(Verdict.NOT_ELIGIBLE);
    }

    // ---- Super Admin requests ----

    @Test
    void aSuperAdminRequestIsDecidedOnlyByAnotherSuperAdmin() {
        assertThat(decide(superAdmin(otherSuperAdmin), RequesterTier.SUPER_ADMIN)).isEqualTo(Verdict.ALLOWED);
        assertThat(decide(hr(otherHr), RequesterTier.SUPER_ADMIN)).isEqualTo(Verdict.NOT_ELIGIBLE);
        assertThat(decide(manager(directManager), RequesterTier.SUPER_ADMIN)).isEqualTo(Verdict.NOT_ELIGIBLE);
    }

    @Test
    void anApproverWhoseEmployeeProfileIsUnknownIsNeverEligible() {
        assertThat(decide(new Approver(null, true, true, Set.of("SUPER_ADMIN")), RequesterTier.STANDARD)).isEqualTo(Verdict.NOT_ELIGIBLE);
    }

    // ---- tier and escalation derivation ----

    @Test
    void theHighestRoleDecidesTheRequestersTier() {
        assertThat(ApprovalPolicy.tierOf(List.of("EMPLOYEE", "MANAGER"))).isEqualTo(RequesterTier.STANDARD);
        assertThat(ApprovalPolicy.tierOf(List.of("EMPLOYEE", "HR"))).isEqualTo(RequesterTier.HR);
        assertThat(ApprovalPolicy.tierOf(List.of("HR", "SUPER_ADMIN"))).isEqualTo(RequesterTier.SUPER_ADMIN);
        assertThat(ApprovalPolicy.tierOf(List.of())).isEqualTo(RequesterTier.STANDARD);
    }

    @Test
    void escalationStatusExplainsWhyARequestIsOffTheNormalRoute() {
        assertThat(ApprovalPolicy.escalationFor(RequesterTier.STANDARD, Optional.of(directManager))).isEqualTo(EscalationStatus.NONE);
        assertThat(ApprovalPolicy.escalationFor(RequesterTier.STANDARD, Optional.empty())).isEqualTo(EscalationStatus.NO_DIRECT_MANAGER);
        assertThat(ApprovalPolicy.escalationFor(RequesterTier.HR, Optional.empty())).isEqualTo(EscalationStatus.AWAITING_PEER_APPROVER);
        assertThat(ApprovalPolicy.escalationFor(RequesterTier.SUPER_ADMIN, Optional.of(directManager))).isEqualTo(EscalationStatus.AWAITING_ANOTHER_SUPER_ADMIN);
    }
}
