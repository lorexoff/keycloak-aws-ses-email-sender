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
package io.github.lorexoff.keycloak.email.mailgun;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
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

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * End-to-end test of the Mailgun email sender: a real Keycloak sends an execute-actions email to a stub of the
 * {@code messages.mime} operation. No Mailgun account and no network are involved.
 */
@KeycloakIntegrationTest(config = MailgunEmailSenderIT.MailgunServerConfig.class)
public class MailgunEmailSenderIT {

    private static final String STUB_CONTEXT_PATH = "/mailgun-integration-test";

    /** The framework's server, repeated here because the server configuration is built before injection. */
    private static final String STUB_AUTHORITY = "127.0.0.1:8500";

    private static final String ARTIFACT_ID = "keycloak-email-sender-mailgun";

    private static final String API_KEY = "fake-mailgun-sending-key";
    private static final String DOMAIN = "mg.keycloak.org";

    private static final String FROM = "no-reply@keycloak.org";
    private static final String FROM_DISPLAY_NAME = "Keycloak Mailgun";
    private static final String RECIPIENT = "mailgun-recipient@keycloak.org";

    @InjectRealm(config = MailgunRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = MailgunUserConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final List<RecordedRequest> recorded = Collections.synchronizedList(new ArrayList<>());

    private volatile HttpHandler responder = exchange -> respond(exchange, 200,
            Map.of("Content-Type", "application/json"),
            "{\"id\":\"<20261223.it@mg.keycloak.org>\",\"message\":\"Queued. Thank you.\"}");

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
    public void sendsTheRawMessageWithTrackingOff() throws Exception {
        executeActionsEmail();

        assertThat(recorded, hasSize(1));
        RecordedRequest request = recorded.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.path(), equalTo(STUB_CONTEXT_PATH + "/v3/" + DOMAIN + "/messages.mime"));
        assertThat(request.headers().getFirst("Authorization"), equalTo("Basic "
                + Base64.getEncoder().encodeToString(("api:" + API_KEY).getBytes(StandardCharsets.US_ASCII))));

        String contentType = request.headers().getFirst("Content-Type");
        assertThat(contentType, startsWith("multipart/form-data; boundary="));
        String delimiter = "--" + contentType.substring(contentType.indexOf('=') + 1);

        String body = new String(request.body(), StandardCharsets.ISO_8859_1);
        StringBuilder head = new StringBuilder(delimiter)
                .append("\r\nContent-Disposition: form-data; name=\"to\"\r\n\r\n" + RECIPIENT + "\r\n");
        for (String option : List.of("o:tracking", "o:tracking-clicks", "o:tracking-opens")) {
            head.append(delimiter).append("\r\nContent-Disposition: form-data; name=\"").append(option)
                    .append("\"\r\n\r\nno\r\n");
        }
        head.append(delimiter).append("\r\nContent-Disposition: form-data; name=\"message\";"
                + " filename=\"message.mime\"\r\nContent-Type: message/rfc822\r\n\r\n");
        String tail = "\r\n" + delimiter + "--\r\n";
        assertThat(body, startsWith(head.toString()));
        assertThat(body, endsWith(tail));

        byte[] mime = body.substring(head.length(), body.length() - tail.length())
                .getBytes(StandardCharsets.ISO_8859_1);
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(mime));
        assertThat(message.getHeader("To", null), equalTo(RECIPIENT));
        assertThat(message.getContentType(), startsWith("multipart/alternative"));
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress(), equalTo(FROM));
        assertThat(from.getPersonal(), equalTo(FROM_DISPLAY_NAME));
    }

    @Test
    public void failsTheAdminOperationWhenMailgunRejectsTheMessage() {
        responder = exchange -> respond(exchange, 401, Map.of("Content-Type", "text/plain"), "Forbidden");

        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);

        assertThat(failure.getResponse().getStatus(), equalTo(500));
        assertThat(failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage(),
                containsString("Mailgun rejected the message (HTTP 401): Forbidden"));
        assertThat(recorded, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                MailgunEmailSenderProviderFactory.class.getPackageName());
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    /**
     * Not {@code HttpServerUtil.sendResponse}: that helper sets the response headers after
     * {@code sendResponseHeaders}, by which point they are no longer sent — so the content type would not reach
     * the client.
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

    public static class MailgunServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            String id = MailgunEmailSenderProviderFactory.PROVIDER_ID;
            return config
                    .dependency("io.github.lorexoff", ARTIFACT_ID)
                    .option("spi-email-sender--provider", id)
                    .spiOption("email-sender", id, "api-key", API_KEY)
                    .spiOption("email-sender", id, "domain", DOMAIN)
                    .spiOption("email-sender", id, "endpoint", "http://" + STUB_AUTHORITY + STUB_CONTEXT_PATH);
        }
    }

    public static class MailgunRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM, "fromDisplayName", FROM_DISPLAY_NAME)));
        }
    }

    public static class MailgunUserConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("mailgun-recipient").name("Mailgun", "Recipient").email(RECIPIENT);
        }
    }
}
