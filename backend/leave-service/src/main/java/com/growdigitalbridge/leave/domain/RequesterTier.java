package com.growdigitalbridge.leave.domain;

/** Which approval route a request follows. Taken from the requester's roles when the request is submitted. */
public enum RequesterTier {
    /** Employees and managers: approved by the direct reporting manager, or by HR. */
    STANDARD,
    /** HR staff: approved by another HR approver or by a Super Admin - never by themselves. */
    HR,
    /** Super Admins: approved by another Super Admin - never by themselves. */
    SUPER_ADMIN
}
