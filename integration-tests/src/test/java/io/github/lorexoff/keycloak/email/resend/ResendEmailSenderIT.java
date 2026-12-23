/*
 * Copyright 2026 The keycloak-email-senders authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.lorexoff.keycloak.email.resend;

import io.github.lorexoff.keycloak.email.ServiceJar;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.ws.rs.WebApplicationException;

import org.keycloak.models.UserModel;
import org.keycloak.representations.idm.ErrorRepresentation;
import org.keycloak.testframework.annotations.InjectHttpServer;
import org.keycloak.testframework.annotations.InjectRealm;
import org.keycloak.testframework.annotations.InjectUser;
import org.keycloak.testframework.annotations.KeycloakIntegrationTest;
import org.keycloak.testframework.realm.ManagedRealm;
import org.keycloak.testframework.realm.ManagedUser;
import org.keycloak.testframework.realm.RealmBuilder;
import org.keycloak.testframework.realm.RealmConfig;
import org.keycloak.testframework.realm.UserBuilder;
import org.keycloak.testframework.realm.UserConfig;
import org.keycloak.testframework.remote.runonserver.InjectRunOnServer;
import org.keycloak.testframework.remote.runonserver.RunOnServerClient;
import org.keycloak.testframework.server.KeycloakServerConfig;
import org.keycloak.testframework.server.KeycloakServerConfigBuilder;
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A real Keycloak with {@code --spi-email-sender--provider=resend} sends an execute-actions email to a stub of the
 * Resend API.
 */
@KeycloakIntegrationTest(config = ResendEmailSenderIT.ResendServerConfig.class)
public class ResendEmailSenderIT {

    /** The HTTP server is shared by every test class, so each one has its own path and removes it again. */
    private static final String STUB_CONTEXT_PATH = "/resend-integration-test";

    /** Where the framework's server binds; the server configuration is built before it can be asked. */
    private static final String STUB_AUTHORITY = "127.0.0.1:8500";

    private static final String ARTIFACT_ID = "keycloak-email-sender-resend";
    private static final String API_KEY = "re_test_not_a_real_key";
    private static final String FROM = "no-reply@keycloak.org";
    private static final String RECIPIENT = "resend-recipient@keycloak.org";

    @InjectRealm(config = ResendRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = ResendUserConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final List<RecordedRequest> recorded = Collections.synchronizedList(new ArrayList<>());

    private volatile HttpHandler responder = ResendEmailSenderIT::sendAccepted;

    @BeforeEach
    public void registerStub() {
        assertThat("the endpoint option must point at the injected HTTP server",
                httpServer.getAddress().getHostString() + ":" + httpServer.getAddress().getPort(),
                equalTo(STUB_AUTHORITY));
        httpServer.createContext(STUB_CONTEXT_PATH, exchange -> {
            recorded.add(RecordedRequest.read(exchange));
            responder.handle(exchange);
        });
    }

    @AfterEach
    public void unregisterStub() {
        httpServer.removeContext(STUB_CONTEXT_PATH);
    }

    @Test
    public void sendsOneEmailToTheApi() throws Exception {
        executeActionsEmail();

        assertThat(recorded, hasSize(1));
        RecordedRequest request = recorded.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.path(), equalTo(STUB_CONTEXT_PATH + "/emails"));
        assertThat(request.headers().getFirst("Authorization"), equalTo("Bearer " + API_KEY));
        assertThat(request.headers().getFirst("User-Agent"), equalTo(ARTIFACT_ID));
        UUID.fromString(request.headers().getFirst("Idempotency-Key"));
        assertThat(request.headers().getFirst("Content-Type"), equalTo("application/json"));

        JsonNode payload = JsonSerialization.mapper.readTree(request.body());
        List<String> fields = new ArrayList<>();
        payload.fieldNames().forEachRemaining(fields::add);
        assertThat(fields, contains("from", "to", "reply_to", "subject", "html", "text"));
        assertThat(payload.get("from").asText(), equalTo("Keycloak Resend <" + FROM + ">"));
        assertThat(payload.get("reply_to").asText(), equalTo("Keycloak Resend <" + FROM + ">"));
        assertThat(payload.get("to").size(), equalTo(1));
        assertThat(payload.get("to").get(0).asText(), equalTo(RECIPIENT));
        assertThat(payload.get("subject").asText(), equalTo("Update Your Account"));
        assertThat(payload.get("html").asText(), containsString("action-token"));
        assertThat(payload.get("text").asText(), containsString("action-token"));
    }

    @Test
    public void failsTheAdminOperationWhenResendRejectsTheMessage() {
        responder = ResendEmailSenderIT::sendRejected;

        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);

        assertThat(failure.getResponse().getStatus(), equalTo(500));
        assertThat(failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage(),
                allOf(containsString("validation_error"), containsString("The domain is not verified.")));
        assertThat(recorded, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                ResendEmailSenderProviderFactory.class.getPackageName());
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    private static void sendAccepted(HttpExchange exchange) throws IOException {
        respond(exchange, 200, Map.of("Content-Type", "application/json"),
                "{\"id\":\"49a3999c-0ce1-4ea6-ab68-afcd6dc2e794\"}");
    }

    private static void sendRejected(HttpExchange exchange) throws IOException {
        respond(exchange, 403, Map.of("Content-Type", "application/json"),
                "{\"statusCode\":403,\"name\":\"validation_error\",\"message\":\"The domain is not verified.\"}");
    }

    /**
     * Not {@code HttpServerUtil.sendResponse}: that helper sets the response headers after
     * {@code sendResponseHeaders}, by which point they are no longer sent —.
     */
    private static void respond(HttpExchange exchange, int status, Map<String, String> headers, String body)
            throws IOException {
        headers.forEach((name, value) -> exchange.getResponseHeaders().set(name, value));
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } finally {
            exchange.close();
        }
    }

    private record RecordedRequest(String method, String path, Headers headers, byte[] body) {

        static RecordedRequest read(HttpExchange exchange) throws IOException {
            Headers headers = new Headers();
            headers.putAll(exchange.getRequestHeaders());
            try (InputStream in = exchange.getRequestBody()) {
                return new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        headers, in.readAllBytes());
            }
        }
    }

    public static class ResendServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            return config
                    .dependency("io.github.lorexoff", ARTIFACT_ID)
                    .option("spi-email-sender--provider", ResendEmailSenderProviderFactory.PROVIDER_ID)
                    .spiOption("email-sender", ResendEmailSenderProviderFactory.PROVIDER_ID, "api-key", API_KEY)
                    .spiOption("email-sender", ResendEmailSenderProviderFactory.PROVIDER_ID, "endpoint",
                            "http://" + STUB_AUTHORITY + STUB_CONTEXT_PATH);
        }
    }

    public static class ResendRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM, "fromDisplayName", "Keycloak Resend")));
        }
    }

    public static class ResendUserConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("resend-recipient").name("Resend", "Recipient").email(RECIPIENT);
        }
    }
}
