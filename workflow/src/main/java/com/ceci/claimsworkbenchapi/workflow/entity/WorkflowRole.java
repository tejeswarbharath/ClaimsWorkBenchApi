package com.ceci.claimsworkbenchapi.workflow.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum WorkflowRole {
    SUBMITTER("Submitter"),
    ADJUSTER("Adjuster"),
    DIRECTOR("Director"),
    FINANCE("Finance"),
    PARTNER_REPAIRER("Partner Repairer"),
    ADMIN_OVERRIDE("Admin Override"),
    SYSTEM("System");

    private final String displayName;
}
