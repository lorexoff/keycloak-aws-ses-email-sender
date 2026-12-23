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

package io.github.lorexoff.keycloak.email.postmark;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A real Keycloak sends through a stub of Postmark's {@code POST /email}: no account and no network. */
@KeycloakIntegrationTest(config = PostmarkEmailSenderIT.PostmarkServerConfig.class)
public class PostmarkEmailSenderIT {

    private static final String STUB_CONTEXT_PATH = "/postmark-integration-test";

    /** The framework's HTTP server; checked against the real one in {@link #registerStub()}. */
    private static final String STUB_AUTHORITY = "127.0.0.1:8500";

    private static final String ARTIFACT_ID = "keycloak-email-sender-postmark";

    private static final String TOKEN = "fake-server-token-for-tests";
    private static final String FROM = "no-reply@keycloak.org";
    private static final String RECIPIENT = "postmark-recipient@keycloak.org";

    private static final String ACCEPTED = "{\"ErrorCode\":0,\"Message\":\"OK\",\"MessageID\":\"postmark-it\"}";

    @InjectRealm(config = PostmarkRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = PostmarkUserConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final List<RecordedRequest> recorded = Collections.synchronizedList(new ArrayList<>());

    private volatile int status = 200;
    private volatile String answer = ACCEPTED;

    @BeforeEach
    public void registerStub() {
        assertThat("the endpoint option must point at the injected HTTP server",
                httpServer.getAddress().getHostString() + ":" + httpServer.getAddress().getPort(),
                equalTo(STUB_AUTHORITY));
        httpServer.createContext(STUB_CONTEXT_PATH, exchange -> {
            recorded.add(RecordedRequest.read(exchange));
            respond(exchange, status, answer);
        });
    }

    @AfterEach
    public void unregisterStub() {
        httpServer.removeContext(STUB_CONTEXT_PATH);
    }

    @Test
    public void sendsTheEmailToPostmark() throws Exception {
        executeActionsEmail();

        assertThat(recorded, hasSize(1));
        RecordedRequest request = recorded.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.path(), equalTo(STUB_CONTEXT_PATH + "/email"));
        assertThat(request.headers().getFirst("X-Postmark-Server-Token"), equalTo(TOKEN));
        assertThat(request.headers().getFirst("Accept"), equalTo("application/json"));
        assertThat(request.headers().getFirst("Content-Type"), equalTo("application/json"));

        JsonNode body = JsonSerialization.mapper.readTree(request.body());
        assertThat(body.path("From").asText(), equalTo("Keycloak Postmark <" + FROM + ">"));
        assertThat(body.path("ReplyTo").asText(), equalTo("Keycloak Postmark <" + FROM + ">"));
        assertThat(body.path("To").asText(), equalTo(RECIPIENT));
        assertThat(body.path("Subject").asText(), containsString("Update"));
        assertThat(body.path("TextBody").asText(), containsString("/login-actions/action-token"));
        assertThat(body.path("HtmlBody").asText(), containsString("/login-actions/action-token"));
        assertThat(body.path("MessageStream").asText(), equalTo("outbound"));
        assertThat(body.path("TrackOpens").toString(), equalTo("false"));
        assertThat(body.path("TrackLinks").asText(), equalTo("None"));
    }

    @Test
    public void failsTheAdminOperationWhenPostmarkRefuses() {
        status = 422;
        answer = "{\"ErrorCode\":406,\"Message\":\"Inactive recipient.\"}";

        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);

        assertThat(failure.getResponse().getStatus(), equalTo(500));
        assertThat(failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage(),
                allOf(containsString("HTTP 422, 406"), containsString("Inactive recipient.")));
        assertThat(recorded, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                PostmarkEmailSenderProviderFactory.class.getPackageName());
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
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

    public static class PostmarkServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            String provider = PostmarkEmailSenderProviderFactory.PROVIDER_ID;
            return config
                    .dependency("io.github.lorexoff", ARTIFACT_ID)
                    .option("spi-email-sender--provider", provider)
                    .spiOption("email-sender", provider, "server-token", TOKEN)
                    .spiOption("email-sender", provider, "endpoint", "http://" + STUB_AUTHORITY + STUB_CONTEXT_PATH);
        }
    }

    public static class PostmarkRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM,
                    "fromDisplayName", "Keycloak Postmark")));
        }
    }

    public static class PostmarkUserConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("postmark-recipient").name("Postmark", "Recipient").email(RECIPIENT);
        }
    }
}
