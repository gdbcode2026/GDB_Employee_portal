package com.growdigitalbridge.leave.domain;

/**
 * Why a pending request is listed under "Needs escalation". There are no automatic timers: HR or a
 * Super Admin works this list manually.
 */
public enum EscalationStatus {
    /** The normal route (the direct manager) is available. */
    NONE,
    /** The requester has no active direct manager, so only HR can decide. */
    NO_DIRECT_MANAGER,
    /** An HR request: needs another HR approver or a Super Admin. */
    AWAITING_PEER_APPROVER,
    /** A Super Admin request: needs another Super Admin. It stays pending until one decides. */
    AWAITING_ANOTHER_SUPER_ADMIN
}
