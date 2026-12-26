package com.cloudbase.dto;

import java.util.List;

/** Email delivery as an administrator sets it up. */
public final class EmailDtos {

    private EmailDtos() {
    }

    public record EmailStatusResponse(boolean enabled) {
    }

    /** Which example emails were sent, and where. */
    public record EmailPreviewResponse(String to, List<String> templates, int count) {
    }

    /** The registered sending domain and the DNS records it still needs. */
    public record EmailDomainResponse(String id, String name, String status, String region, List<DnsRecord> records) {
    }

    public record DnsRecord(String record, String name, String type, String ttl, String status, String value, Integer priority) {
    }
}
