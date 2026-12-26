package com.cloudbase.controller;

import com.cloudbase.dto.WebhookResponse;
import com.cloudbase.service.deploy.GitHubWebhookService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Receives GitHub's webhook deliveries. Unauthenticated: each one proves itself with its HMAC signature. */
@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final GitHubWebhookService webhooks;

    public WebhookController(GitHubWebhookService webhooks) {
        this.webhooks = webhooks;
    }

    /** The body is taken as raw bytes: the signature covers exactly what was sent. */
    @PostMapping("/github")
    public ResponseEntity<WebhookResponse> onGitHubEvent(
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Event", required = false) String event,
            @RequestBody(required = false) byte[] body) {
        WebhookResponse result = webhooks.handle(body == null ? new byte[0] : body, signature, event);
        return ResponseEntity.status(result.ignored() == null ? HttpStatus.ACCEPTED : HttpStatus.OK).body(result);
    }
}
