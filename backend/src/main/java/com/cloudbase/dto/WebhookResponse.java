package com.cloudbase.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What a webhook delivery led to; GitHub shows it on the hook's page. Either it was ignored, with the reason, or it
 * says how many services it matched, deployed, only noted, or could not be applied to.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WebhookResponse(
        Boolean ignored,
        String reason,
        Integer matched,
        Integer triggered,
        Integer recorded,
        Integer failed
) {
    public static WebhookResponse ignored(String reason) {
        return new WebhookResponse(true, reason, null, null, null, null);
    }

    public static WebhookResponse applied(int matched, int triggered, int recorded, int failed) {
        return new WebhookResponse(null, null, matched, triggered, recorded, failed);
    }
}
