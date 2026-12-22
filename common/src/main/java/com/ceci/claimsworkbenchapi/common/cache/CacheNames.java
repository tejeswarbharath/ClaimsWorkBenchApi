package com.ceci.claimsworkbenchapi.common.cache;

import java.util.List;

public final class CacheNames {

    public static final String CLAIMS_DETAIL = "claims::detail";
    public static final String CLAIMS_SUMMARY = "claims::summary";
    public static final String CLAIMS_LIST = "claims::list";
    public static final String DOCUMENTS_LIST = "documents::list";
    public static final String WORKFLOW_EVENTS = "workflow::events";

    public static final List<String> ALL = List.of(
            CLAIMS_DETAIL,
            CLAIMS_SUMMARY,
            CLAIMS_LIST,
            DOCUMENTS_LIST,
            WORKFLOW_EVENTS
    );

    private CacheNames() {
    }
}
