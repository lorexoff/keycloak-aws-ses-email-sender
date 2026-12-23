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

package io.github.lorexoff.keycloak.email.microsoft;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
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

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The token request and the message of a real Keycloak email, as Microsoft would receive them. */
@KeycloakIntegrationTest(config = Microsoft365EmailSenderIT.ServerConfig.class)
public class Microsoft365EmailSenderIT {

    static final String ARTIFACT_ID = "keycloak-email-sender-microsoft-365";
    static final String TENANT_ID = "11111111-2222-3333-4444-555555555555";
    static final String CLIENT_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String CLIENT_SECRET = "fake-client-secret";

    /** With a plus sign, which has to arrive as one through Keycloak's own HTTP client. */
    private static final String SENDER = "keycloak+mailbox@keycloak.org";
    private static final String FROM = "no-reply@keycloak.org";
    private static final String FROM_DISPLAY_NAME = "Keycloak, Graph";
    private static final String RECIPIENT = "graph-recipient@keycloak.org";

    private static final Pattern ACTION_TOKEN = Pattern.compile("action-token\\?key=([^&\\s]+)");

    @InjectRealm(config = SenderRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = RecipientConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    private final GraphStub stub = new GraphStub();

    @BeforeEach
    public void registerStub() {
        stub.register(httpServer);
    }

    @AfterEach
    public void unregisterStub() {
        GraphStub.unregister(httpServer);
    }

    @Test
    public void sendsTheMessageOnceAndLogsNothingSensitive() throws Exception {
        executeActionsEmail();

        assertThat(stub.messages, hasSize(1));
        GraphStub.Request request = stub.messages.get(0);
        assertThat(request.method(), equalTo("POST"));
        assertThat(request.path(), equalTo("/graph/v1.0/users/" + SENDER + "/sendMail"));
        assertThat(request.headers().get("Content-Type"), equalTo(List.of("text/plain")));
        assertThat(request.headers().get("Authorization"), equalTo(List.of("Bearer " + GraphStub.lastToken())));

        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getDecoder().decode(request.body())));
        assertThat(message.getHeader("To", null), equalTo(RECIPIENT));
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress(), equalTo(FROM));
        assertThat(from.getPersonal(), equalTo(FROM_DISPLAY_NAME));
        assertThat(message.getContentType(), startsWith("multipart/alternative"));

        Matcher link = ACTION_TOKEN.matcher(((MimeMultipart) message.getContent()).getBodyPart(0).getContent().toString());
        assertThat("the email has an action link", link.find(), is(true));

        String log = serverLog();
        assertThat(log, containsString("Microsoft 365 accepted an email for delivery (request-id=graph-request-1"
                + " client-request-id=" + request.headers().getFirst("client-request-id") + ")"));
        assertThat("action token in the log", log.contains(link.group(1)), is(false));
        assertThat("access token in the log", log.contains(GraphStub.TOKEN_PREFIX), is(false));
        assertThat("client secret in the log", log.contains(CLIENT_SECRET), is(false));
        assertThat("recipient in the log", log.contains(RECIPIENT), is(false));
    }

    @Test
    public void requestsANewTokenAfterARefusedOneAndThenReusesIt() {
        stub.status = 401;
        stub.body = "{\"error\":{\"code\":\"InvalidAuthenticationToken\",\"message\":\"Access token has expired.\"}}";
        assertThat(failure(), containsString("InvalidAuthenticationToken"));
        assertThat("a refused message is not sent again", stub.messages, hasSize(1));

        stub.status = 202;
        stub.body = "";
        stub.tokenRequests.clear();
        stub.messages.clear();
        executeActionsEmail();
        executeActionsEmail();

        assertThat(stub.messages, hasSize(2));
        for (GraphStub.Request message : stub.messages) {
            assertThat(message.headers().get("Authorization"), equalTo(List.of("Bearer " + GraphStub.lastToken())));
        }
        assertThat(stub.tokenRequests, hasSize(1));
        GraphStub.Request token = stub.tokenRequests.get(0);
        assertThat(token.method(), equalTo("POST"));
        assertThat(token.path(), equalTo("/entra/" + TENANT_ID + "/oauth2/v2.0/token"));
        assertThat(List.of(token.body().split("&")).stream().sorted().toList(), equalTo(List.of(
                "client_id=" + CLIENT_ID,
                "client_secret=" + CLIENT_SECRET,
                "grant_type=client_credentials",
                "scope=https%3A%2F%2Fgraph.microsoft.com%2F.default")));
    }

    @Test
    public void tellsTheAdministratorWhyGraphRefused() {
        stub.status = 403;
        stub.body = "{\"error\":{\"code\":\"ErrorAccessDenied\",\"message\":\"Access is denied for " + RECIPIENT + ".\"}}";

        String failure = failure();

        assertThat(failure, containsString("Microsoft 365 rejected the message (HTTP 403, ErrorAccessDenied)"));
        assertThat(failure, containsString("check its Mail.Send permission"));
        assertThat(failure, containsString("[request-id: graph-request-1]"));
        assertThat(failure, not(containsString(RECIPIENT)));
        assertThat(stub.messages, hasSize(1));
    }

    @Test
    public void runsTheReleasedJar() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));

        ServiceJar.assertDeployedWithRelocatedCore(keycloakHome, ARTIFACT_ID,
                Microsoft365EmailSenderProviderFactory.class.getPackageName());
    }

    /** The server runs on this machine, as the check of its providers/ directory relies on too. */
    private String serverLog() throws Exception {
        String keycloakHome = runOnServer.fetchString(session -> System.getProperty("kc.home.dir"));
        return Files.readString(Path.of(keycloakHome, "data", "log", "keycloak.log"));
    }

    private void executeActionsEmail() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));
    }

    private String failure() {
        WebApplicationException failure = assertThrows(WebApplicationException.class, this::executeActionsEmail);
        assertThat(failure.getResponse().getStatus(), equalTo(500));
        return failure.getResponse().readEntity(ErrorRepresentation.class).getErrorMessage();
    }

    static KeycloakServerConfigBuilder sender(KeycloakServerConfigBuilder config) {
        String id = Microsoft365EmailSenderProviderFactory.PROVIDER_ID;
        return config
                .dependency("io.github.lorexoff", ARTIFACT_ID)
                .option("spi-email-sender--provider", id)
                .spiOption("email-sender", id, "tenant-id", TENANT_ID)
                .spiOption("email-sender", id, "client-id", CLIENT_ID)
                .spiOption("email-sender", id, "sender", SENDER)
                .spiOption("email-sender", id, "endpoint", GraphStub.GRAPH_URL)
                .spiOption("email-sender", id, "authority-host", GraphStub.ENTRA_URL);
    }

    public static class ServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            // At DEBUG, the level at which the sender logs an accepted email.
            config.log().handlers(KeycloakServerConfigBuilder.LogHandlers.CONSOLE, KeycloakServerConfigBuilder.LogHandlers.FILE)
                    .categoryLevel("io.github.lorexoff", "debug");
            return sender(config).spiOption("email-sender", Microsoft365EmailSenderProviderFactory.PROVIDER_ID,
                    "client-secret", CLIENT_SECRET);
        }
    }

    public static class SenderRealmConfig implements RealmConfig {

        @Override
        public RealmBuilder configure(RealmBuilder realm) {
            return realm.update(rep -> rep.setSmtpServer(Map.of("from", FROM, "fromDisplayName", FROM_DISPLAY_NAME)));
        }
    }

    public static class RecipientConfig implements UserConfig {

        @Override
        public UserBuilder configure(UserBuilder user) {
            return user.username("graph-recipient").name("Graph", "Recipient").email(RECIPIENT);
        }
    }
}
