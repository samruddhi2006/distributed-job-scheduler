package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class CancelRunResponse {

    private JobRunResponse run;
    /**
     * True when the run was RUNNING: the request was accepted and future lease
     * renewals revoked, but an already-started external side effect may still
     * complete. Only QUEUED cancellations stop durably.
     */
    private boolean sideEffectMayContinue;
}
