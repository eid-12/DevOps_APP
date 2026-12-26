package com.cloudbase.controller;

import com.cloudbase.dto.ProjectDtos.DomainCheckResponse;
import com.cloudbase.dto.ProjectDtos.SetCustomDomainRequest;
import com.cloudbase.dto.ProjectDtos.SetSubdomainRequest;
import com.cloudbase.dto.ProjectDtos.SetVanitySubdomainRequest;
import com.cloudbase.dto.ProjectDtos.VanityStatusResponse;
import com.cloudbase.dto.ServiceResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.service.domain.CustomDomainService;
import com.cloudbase.service.domain.VanitySubdomainService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public addresses of a service: the account's one vanity name and the user's own domains. */
@RestController
@RequestMapping("/api/projects/services/{serviceId}")
public class ServiceDomainController {

    private final CustomDomainService customDomains;
    private final VanitySubdomainService vanity;

    public ServiceDomainController(CustomDomainService customDomains, VanitySubdomainService vanity) {
        this.customDomains = customDomains;
        this.vanity = vanity;
    }

    @GetMapping("/custom-domain/check")
    public DomainCheckResponse checkCustomDomain(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                                 @RequestParam(defaultValue = "") String domain) {
        return customDomains.check(serviceId, user, domain);
    }

    @PutMapping("/custom-domain")
    public ServiceResponse setCustomDomain(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                           @Valid @RequestBody SetCustomDomainRequest request) {
        return ServiceResponse.from(customDomains.request(serviceId, user, request.domain()));
    }

    /** Older clients; the same as setting a custom domain. */
    @PutMapping("/subdomain")
    public ServiceResponse setSubdomain(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                        @Valid @RequestBody SetSubdomainRequest request) {
        return ServiceResponse.from(customDomains.request(serviceId, user, request.subdomain()));
    }

    @PostMapping("/custom-domain/verify")
    public ServiceResponse verifyCustomDomain(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(customDomains.verify(serviceId, user));
    }

    @DeleteMapping("/custom-domain")
    public ServiceResponse clearCustomDomain(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(customDomains.request(serviceId, user, ""));
    }

    @GetMapping("/vanity-subdomain")
    public VanityStatusResponse vanityStatus(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return vanity.status(user, serviceId);
    }

    @GetMapping("/vanity-subdomain/check")
    public DomainCheckResponse checkVanity(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                           @RequestParam(defaultValue = "") String slug) {
        return vanity.check(user, serviceId, slug);
    }

    @PutMapping("/vanity-subdomain")
    public ServiceResponse claimVanity(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                       @Valid @RequestBody SetVanitySubdomainRequest request) {
        return ServiceResponse.from(vanity.claim(user, serviceId, request.slug()));
    }

    @DeleteMapping("/vanity-subdomain")
    public ServiceResponse releaseVanity(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(vanity.release(user, serviceId));
    }
}
