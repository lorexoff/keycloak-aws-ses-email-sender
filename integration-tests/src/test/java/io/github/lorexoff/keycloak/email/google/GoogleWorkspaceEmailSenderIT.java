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

package io.github.lorexoff.keycloak.email.google;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;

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
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * End-to-end test of the Google Workspace email sender: a real Keycloak signs with a key file made for the test,
 * exchanges the assertion at the provider's real token endpoint, which {@link FakeGoogleTokenServer} answers
 * for, and sends to a stub of the Gmail API.
 */
@KeycloakIntegrationTest(config = GoogleWorkspaceEmailSenderIT.GoogleServerConfig.class)
public class GoogleWorkspaceEmailSenderIT {

    /** The injected HTTP server is shared by every test class, so the context path is unique and removed again. */
    private static final String STUB_CONTEXT_PATH = "/google-workspace-integration-test";

    /** Where the framework's server listens; {@link #registerGmailStub()} checks it. */
    private static final String STUB_AUTHORITY = "127.0.0.1:8500";

    private static final String ARTIFACT_ID = "keycloak-email-sender-google-workspace";

    private static final String SERVICE_ACCOUNT = "keycloak@fake-project.iam.gserviceaccount.com";
    private static final String ACCESS_TOKEN = "fake-gmail-token";
    private static final String SENDER = "mailer@keycloak.org";
    private static final String FROM = "no-reply@keycloak.org";
    private static final String FROM_DISPLAY_NAME = "Keycloak Google";
    private static final String RECIPIENT = "google-recipient@keycloak.org";

    @InjectRealm(config = GoogleRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = GoogleUserConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final List<RecordedRequest> recorded = Collections.synchronizedList(new ArrayList<>());

    private volatile int responseStatus = 200;
    private volatile String responseBody = "{\"id\":\"fake-message-id\",\"labelIds\":[\"SENT\"]}";

    @BeforeEach
    public void registerGmailStub() {
        assertThat("the endpoint option must point at the injected HTTP server",
                httpServer.getAddress().getHostString() + ":" + httpServer.getAddress().getPort(),
                equalTo(STUB_AUTHORITY));

        httpServer.createContext(STUB_CONTEXT_PATH, exchange -> {
            try (exchange) {
                recorded.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("Content-Type"), exchange.getRequestBody().readAllBytes()));
                byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(responseStatus, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        });
    }

    @AfterEach
    public void unregisterGmailStub() {
        httpServer.removeContext(STUB_CONTEXT_PATH);
    }

    @Test
    public void sendsTheMessageWithADelegatedToken() throws Exception {
        executeActionsEmail();

        assertThat(recorded, hasSize(1));
        RecordedRequest request = recorded.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.uri(), equalTo(STUB_CONTEXT_PATH + "/gmail/v1/users/me/messages/send"));
        assertThat(request.authorization(), equalTo("Bearer " + ACCESS_TOKEN));
        assertThat(request.contentType(), equalTo("application/json"));

        JsonNode payload = JsonSerialization.mapper.readTree(request.body());
        assertThat(payload.size(), equalTo(1));
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getUrlDecoder().decode(payload.get("raw").textValue())));
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress(), equalTo(FROM));
        assertThat(from.getPersonal(), equalTo(FROM_DISPLAY_NAME));
        assertThat(message.getHeader("To", null), equalTo(RECIPIENT));
        assertThat(message.getContentType(), startsWith("multipart/alternative"));

        assertAssertion();
    }

    @Test
    public void failsTheAdminOperationWhenGmailRefusesTheMessage() {
        responseStatus = 403;
        responseBody = "{\"error\":{\"code\":403,\"message\":\"The domain administrators have disabled Gmail apps.\","
                + "\"errors\":[{\"domain\":\"global\",\"reason\":\"domainPolicy\","
                + "\"message\":\"The domain administrators have disabled Gmail apps.\"}]}}";

        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);

        assertThat(failure.getResponse().getStatus(), equalTo(500));
        assertThat(failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage(),
                containsString("Google Workspace rejected the message (HTTP 403, domainPolicy): The domain administrators"
                        + " have disabled Gmail apps."));
        assertThat(recorded, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                GoogleWorkspaceEmailSenderProviderFactory.class.getPackageName());
    }

    /** One exchange for the whole class, whatever the order of the tests: the server keeps the token. */
    private static void assertAssertion() throws Exception {
        List<FakeGoogleTokenServer.Exchange> exchanges = Google.INSTANCE.tokenServer.exchanges();
        assertThat(exchanges, hasSize(1));
        FakeGoogleTokenServer.Exchange exchange = exchanges.get(0);
        assertThat(exchange.tunnel(), startsWith("CONNECT oauth2.googleapis.com:443 "));
        assertThat(exchange.requestLine(), startsWith("POST /token "));

        Map<String, String> form = Arrays.stream(exchange.body().split("&")).map(field -> field.split("=", 2))
                .collect(Collectors.toMap(field -> field[0], field -> URLDecoder.decode(field[1], StandardCharsets.UTF_8)));
        String assertion = form.get("assertion");
        assertThat(form, equalTo(Map.of("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer",
                "assertion", assertion)));

        String[] parts = assertion.split("\\.");
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(Google.INSTANCE.keys.getPublic());
        signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat("signed with the key file", signature.verify(Base64.getUrlDecoder().decode(parts[2])), equalTo(true));

        JsonNode claims = JsonSerialization.mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(claims.get("iss").textValue(), equalTo(SERVICE_ACCOUNT));
        assertThat(claims.get("sub").textValue(), equalTo(SENDER));
        assertThat(claims.get("aud").textValue(), equalTo("https://oauth2.googleapis.com/token"));
        assertThat(claims.get("scope").textValue(), equalTo("https://www.googleapis.com/auth/gmail.send"));
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    private record RecordedRequest(String method, String uri, String authorization, String contentType, byte[] body) {
    }

    /** What has to exist before the server starts: a service account key file, and Google's token endpoint. */
    private enum Google {

        INSTANCE;

        private final KeyPair keys;
        private final Path keyFile;
        private final FakeGoogleTokenServer tokenServer;

        Google() {
            try {
                Path directory = Files.createTempDirectory("google-workspace-it");
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                keys = generator.generateKeyPair();
                keyFile = Files.write(directory.resolve("key.json"), JsonSerialization.writeValueAsBytes(Map.of(
                        "type", "service_account",
                        "private_key_id", "fake-key-id",
                        "private_key", "-----BEGIN PRIVATE KEY-----\n"
                                + Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded())
                                + "\n-----END PRIVATE KEY-----\n",
                        "client_email", SERVICE_ACCOUNT)));
                tokenServer = new FakeGoogleTokenServer(directory,
                        "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
            } catch (Exception e) {
                throw new IllegalStateException("Could not prepare the fake Google", e);
            }
        }
    }

    public static class GoogleServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            String id = GoogleWorkspaceEmailSenderProviderFactory.PROVIDER_ID;
            return config
                    .dependency("io.github.lorexoff", ARTIFACT_ID)
                    .option("spi-email-sender--provider", id)
                    .spiOption("email-sender", id, "authentication", "key-file")
                    .spiOption("email-sender", id, "sender", SENDER)
                    .spiOption("email-sender", id, "key-file", Google.INSTANCE.keyFile.toString())
                    .spiOption("email-sender", id, "endpoint", "http://" + STUB_AUTHORITY + STUB_CONTEXT_PATH)
                    .option("truststore-paths", Google.INSTANCE.tokenServer.certificate().toString())
                    .spiOption("connections-http-client", "default", "proxy-mappings",
                            FakeGoogleTokenServer.HOST + ";" + Google.INSTANCE.tokenServer.proxyUrl());
        }
    }

    public static class GoogleRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM, "fromDisplayName", FROM_DISPLAY_NAME)));
        }
    }

    public static class GoogleUserConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("google-recipient").name("Google", "Recipient").email(RECIPIENT);
        }
    }
}
