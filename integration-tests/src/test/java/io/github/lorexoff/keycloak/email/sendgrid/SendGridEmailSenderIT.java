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
package io.github.lorexoff.keycloak.email.sendgrid;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import jakarta.ws.rs.WebApplicationException;

import io.github.lorexoff.keycloak.email.ServiceJar;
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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** End-to-end test of the SendGrid email sender against a stub of the Mail Send API. */
@KeycloakIntegrationTest(config = SendGridEmailSenderIT.SendGridServerConfig.class)
public class SendGridEmailSenderIT {

    private static final String STUB_CONTEXT_PATH = "/sendgrid-integration-test";

    /** Where the framework's HTTP server listens; checked against the injected one in the setup. */
    private static final String STUB_AUTHORITY = "127.0.0.1:8500";

    private static final String ARTIFACT_ID = "keycloak-email-sender-sendgrid";

    private static final String API_KEY = "SG.fake-integration-test-key";

    private static final String FROM = "no-reply@keycloak.org";
    private static final String FROM_DISPLAY_NAME = "Keycloak SendGrid";
    private static final String RECIPIENT = "sendgrid-recipient@keycloak.org";

    @InjectRealm(config = SendGridRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = SendGridUserConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final List<RecordedRequest> recorded = Collections.synchronizedList(new ArrayList<>());

    private volatile int status = 202;

    private volatile String responseBody = "";

    @BeforeEach
    public void registerStub() {
        assertThat("the endpoint option must point at the injected HTTP server",
                httpServer.getAddress().getHostString() + ":" + httpServer.getAddress().getPort(),
                equalTo(STUB_AUTHORITY));

        httpServer.createContext(STUB_CONTEXT_PATH, exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                recorded.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"), in.readAllBytes()));
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("X-Message-ID", "sendgrid-it");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
    }

    @AfterEach
    public void unregisterStub() {
        httpServer.removeContext(STUB_CONTEXT_PATH);
    }

    @Test
    public void sendsTheEmailOnce() throws IOException {
        executeActionsEmail();

        assertThat(recorded, hasSize(1));
        RecordedRequest request = recorded.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.path(), equalTo(STUB_CONTEXT_PATH + "/v3/mail/send"));
        assertThat(request.authorization(), equalTo("Bearer " + API_KEY));

        // The subject and the bodies are Keycloak's templates, with a fresh action token: everything
        // around them is compared as a whole.
        JsonNode payload = JsonSerialization.mapper.readTree(request.body());
        assertThat(payload.get("content").findValuesAsText("type"), equalTo(List.of("text/plain", "text/html")));
        assertThat(payload.get("content").get(0).get("value").asText(), containsString("action-token"));
        assertThat(payload.get("content").get(1).get("value").asText(), containsString("action-token"));
        assertThat(payload.get("subject").asText().isBlank(), equalTo(false));
        ((ObjectNode) payload).remove(List.of("content", "subject"));
        assertThat(payload, equalTo(JsonSerialization.mapper.readTree(
                "{\"from\":{\"email\":\"" + FROM + "\",\"name\":\"" + FROM_DISPLAY_NAME + "\"},"
                        + "\"reply_to\":{\"email\":\"" + FROM + "\",\"name\":\"" + FROM_DISPLAY_NAME + "\"},"
                        + "\"personalizations\":[{\"to\":[{\"email\":\"" + RECIPIENT + "\"}]}],"
                        + "\"tracking_settings\":{\"click_tracking\":{\"enable\":false,\"enable_text\":false},"
                        + "\"open_tracking\":{\"enable\":false},\"subscription_tracking\":{\"enable\":false},"
                        + "\"ganalytics\":{\"enable\":false}},"
                        + "\"mail_settings\":{\"footer\":{\"enable\":false}}}")));
    }

    @Test
    public void failsTheAdminOperationWhenSendGridRefuses() {
        status = 403;
        responseBody = "{\"errors\":[{\"message\":\"The from address does not match a verified Sender Identity.\","
                + "\"field\":\"from\"}]}";

        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);

        assertThat(failure.getResponse().getStatus(), equalTo(500));
        assertThat(failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage(),
                containsString("SendGrid rejected the message (HTTP 403): from: The from address does not match"));
        assertThat(recorded, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                SendGridEmailSenderProviderFactory.class.getPackageName());
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    private record RecordedRequest(String method, String path, String authorization, byte[] body) {
    }

    public static class SendGridServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            return config
                    .dependency("io.github.lorexoff", ARTIFACT_ID)
                    .option("spi-email-sender--provider", SendGridEmailSenderProviderFactory.PROVIDER_ID)
                    .spiOption("email-sender", SendGridEmailSenderProviderFactory.PROVIDER_ID, "api-key", API_KEY)
                    .spiOption("email-sender", SendGridEmailSenderProviderFactory.PROVIDER_ID, "endpoint",
                            "http://" + STUB_AUTHORITY + STUB_CONTEXT_PATH);
        }
    }

    public static class SendGridRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM, "fromDisplayName", FROM_DISPLAY_NAME)));
        }
    }

    public static class SendGridUserConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("sendgrid-recipient").name("SendGrid", "Recipient").email(RECIPIENT);
        }
    }
}
