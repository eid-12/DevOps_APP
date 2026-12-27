package com.cloudbase.portainer;

import com.cloudbase.service.PlatformSettingsService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Portainer 2.45 answers a stack call at once and does the work afterwards: a deploy must wait for the real end. */
class StackClientTest {

    private static final String DEPLOYING = "{\"Id\":7,\"Name\":\"app\",\"EndpointId\":1,\"Status\":3,\"DeploymentStatus\":[{\"Status\":3}]}";
    private static final String ACTIVE = "{\"Id\":7,\"Name\":\"app\",\"EndpointId\":1,\"Status\":1}";

    private record Answer(int status, String body) {
    }

    private final Queue<Answer> answers = new ArrayDeque<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private StackClient stacks;

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            Answer answer = answers.remove();
            byte[] body = answer.body().getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        PlatformSettingsService settings = mock(PlatformSettingsService.class);
        when(settings.get(anyString())).thenReturn("");
        when(settings.get(PlatformSettingsService.PORTAINER_URL)).thenReturn("http://127.0.0.1:" + server.getAddress().getPort());
        when(settings.getInt(eq(PlatformSettingsService.PORTAINER_ENDPOINT_ID), anyInt())).thenReturn(1);
        when(settings.cloudflareAccessHeaders()).thenReturn(Map.of());
        stacks = new StackClient(new PortainerConnection(settings, WebClient.builder()));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private PortainerStack upsert(Integer knownId) {
        return stacks.upsert("app", "services: {}", List.of(), knownId, true).block(Duration.ofSeconds(20));
    }

    private void answer(int status, String body) {
        answers.add(new Answer(status, body));
    }

    @Test
    void aNewStackIsReadyOnlyWhenPortainerIsDoneWithIt() {
        answer(200, "[]");
        answer(200, DEPLOYING);
        answer(200, DEPLOYING);
        answer(200, ACTIVE);

        assertThat(upsert(null).isDeploying()).isFalse();
        assertThat(calls).containsExactly("GET /api/stacks", "POST /api/stacks/create/standalone/string",
                "GET /api/stacks/7", "GET /api/stacks/7");
    }

    @Test
    void anOlderPortainerThatAnswersWhenDoneIsNotAskedAgain() {
        answer(200, ACTIVE);

        upsert(7);
        assertThat(calls).containsExactly("PUT /api/stacks/7");
    }

    @Test
    void whatFailsAfterTheAnswerFailsTheDeployWithPortainersReason() {
        answer(200, DEPLOYING);
        answer(200, "{\"Id\":7,\"Status\":4,\"DeploymentStatus\":[{\"Status\":3},{\"Status\":4,\"Message\":\"nginx:nope: not found\"}]}");

        assertThatThrownBy(() -> upsert(7)).hasMessageContaining("update failed").hasMessageContaining("nginx:nope: not found");
    }

    @Test
    void anUpdateWaitsForTheOneThatStillRuns() {
        answer(409, "{\"message\":\"Unable to update stack\",\"details\":\"Stack deployment is already in progress\"}");
        answer(200, DEPLOYING);
        answer(200, ACTIVE);
        answer(200, DEPLOYING);
        answer(200, ACTIVE);

        upsert(7);
        assertThat(calls).containsExactly("PUT /api/stacks/7", "GET /api/stacks/7", "GET /api/stacks/7",
                "PUT /api/stacks/7", "GET /api/stacks/7");
    }

    @Test
    void oneLostAnswerWhileWaitingDoesNotFailTheDeploy() {
        answer(200, DEPLOYING);
        answer(502, "{}");
        answer(200, ACTIVE);

        assertThat(upsert(7).id()).isEqualTo(7);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "postgres://u:p@db:5432/x?a=b | \"postgres://u:p@db:5432/x?a=b\"",
            "s3cret-Value_1.0/=           | s3cret-Value_1.0/=",
            "pa$$w0rd$HOME                | \"pa\\$\\$w0rd\\$HOME\"",
            "a #b                         | \"a #b\"",
            "{\"k\":\"back\\slash\"}         | \"{\\\"k\\\":\\\"back\\\\slash\\\"}\""})
    void aValueReachesTheContainerAsTyped(String typed, String written) {
        assertThat(StackClient.asEnvFileValues(List.of(Map.of("name", "K", "value", typed))))
                .containsExactly(Map.of("name", "K", "value", written));
    }

    @Test
    void aValueOfSeveralLinesStaysOneValue() {
        assertThat(StackClient.asEnvFileValues(List.of(Map.of("name", "KEY", "value", "one\ntwo\r\n"))))
                .containsExactly(Map.of("name", "KEY", "value", "\"one\\ntwo\\r\\n\""));
    }
}
