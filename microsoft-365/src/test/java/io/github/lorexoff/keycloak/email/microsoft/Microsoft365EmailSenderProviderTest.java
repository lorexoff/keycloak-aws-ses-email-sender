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
import java.io.IOException;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.arrayContaining;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Microsoft365EmailSenderProviderTest {

    private static final String RECIPIENT = "user@example.com";
    private static final String FAKE_SECRET = "fake-client-secret";
    private static final String UUID_PATTERN = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";

    private final FakeTransport transport = new FakeTransport();
    private final Map<String, String> options = new HashMap<>(Map.of(
            "tenant-id", "11111111-2222-3333-4444-555555555555",
            "client-id", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "client-secret", FAKE_SECRET,
            "sender", "keycloak@example.com"));
    private final Map<String, String> realm = new HashMap<>(Map.of("from", "no-reply@example.com"));

    private Microsoft365Config config;

    @Test
    void sendsTheMimeMessageInBase64() throws Exception {
        realm.put("fromDisplayName", "Società \"Uno\", Login");
        realm.put("replyTo", "help@example.com");
        realm.put("timeout", "2500");
        issueToken("fake.token.1").respondWith(202, "");

        send();

        TransportRequest request = transport.request(1);
        assertThat(request.method(), is("POST"));
        assertThat(request.uri().toString(),
                is("https://graph.microsoft.com/v1.0/users/keycloak%40example.com/sendMail"));
        assertThat(new TreeSet<>(request.headers().keySet()).toArray(),
                arrayContaining("Authorization", "Content-Type", "client-request-id"));
        assertThat(request.headers().get("Authorization"), is("Bearer fake.token.1"));
        assertThat(request.headers().get("Content-Type"), is("text/plain"));
        assertThat(request.headers().get("client-request-id"), matchesPattern(UUID_PATTERN));
        assertThat(request.connectTimeoutMillis(), is(10_000));
        assertThat(request.readTimeoutMillis(), is(2500));

        // The strict decoder: Graph documents standard base64, so neither line breaks nor the URL alphabet.
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getDecoder().decode(request.body())));
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress(), is("no-reply@example.com"));
        assertThat(from.getPersonal(), is("Società \"Uno\", Login"));
        assertThat(message.getReplyTo()[0].toString(), is("help@example.com"));
        assertThat(message.getHeader("To", null), is(RECIPIENT));
        assertThat(message.getSubject(), is("Réinitialiser"));
        MimeMultipart body = (MimeMultipart) message.getContent();
        assertThat(body.getCount(), is(2));
        assertThat(body.getBodyPart(0).getContent(), is("text body"));
        assertThat(body.getBodyPart(1).getContent(), is("<p>html body</p>"));
    }

    @Test
    void neverLetsTheRealmChooseTheMailbox() throws Exception {
        realm.put("from", "ceo@example.com");
        issueToken("fake.token.1").respondWith(202, "");

        send();

        TransportRequest request = transport.lastRequest();
        assertThat(request.uri().getRawPath(), is("/v1.0/users/keycloak%40example.com/sendMail"));
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getDecoder().decode(request.body())));
        assertThat("Graph decides about the From address", message.getHeader("From", null), is("ceo@example.com"));
    }

    @Test
    void reusesTheTokenAndGivesEachRequestItsOwnId() throws Exception {
        issueToken("fake.token.1").respondWith(202, "").respondWith(202, "");

        send();
        send();

        assertThat(transport.requestCount(), is(3));
        assertThat(transport.request(2).headers().get("Authorization"), is("Bearer fake.token.1"));
        assertThat(transport.request(2).headers().get("client-request-id"),
                is(not(transport.request(1).headers().get("client-request-id"))));
    }

    @Test
    void dropsARefusedTokenAndDoesNotSendAgain() throws Exception {
        issueToken("fake.token.1").respondWith(401, "{\"error\":{\"code\":\"InvalidAuthenticationToken\","
                + "\"message\":\"Access token has expired or is not yet valid.\"}}");

        assertThat(failure(), is("Microsoft 365 rejected the message (HTTP 401, InvalidAuthenticationToken): Access token"
                + " has expired or is not yet valid."));
        assertThat("one token and one message", transport.requestCount(), is(2));

        issueToken("fake.token.2").respondWith(202, "");
        send();
        assertThat(transport.requestCount(), is(4));
        assertThat(transport.lastRequest().headers().get("Authorization"), is("Bearer fake.token.2"));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 429, 500, 503})
    void keepsTheTokenAfterAnyOtherRefusalAndDoesNotSendAgain(int status) throws Exception {
        issueToken("fake.token.1").respondWith(status, "{\"error\":{\"code\":\"Refused\",\"message\":\"The user '"
                + RECIPIENT + "' is refused.\"}}");

        String failure = failure();
        assertThat(failure, containsString("Microsoft 365 rejected the message (HTTP " + status + ", Refused)"));
        assertThat(failure, not(containsString(RECIPIENT)));
        assertThat(transport.requestCount(), is(2));

        transport.respondWith(202, "");
        send();
        assertThat("no other token was requested", transport.requestCount(), is(3));
    }

    @Test
    void sendsNothingWithoutAToken() {
        transport.respondWith(400, "{\"error\":\"unauthorized_client\"}");

        assertThat(failure(),
                is("Microsoft Entra ID refused to issue an access token (HTTP 400, unauthorized_client)"));
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void doesNotSendAgainWhenTheAnswerIsLost() {
        issueToken("fake.token.1").failWith(new IOException("Read timed out"));

        assertThat(failure(), is("Could not reach Microsoft 365 at graph.microsoft.com: Read timed out"));
        assertThat(transport.requestCount(), is(2));
    }

    @Test
    void logsTheRequestIdsAndNothingPersonalOrSecret() throws Exception {
        issueToken("fake.token.1").respondWith(202, Map.of("Request-Id", "graph-1"), "").respondWith(202, "");

        try (CapturedLog log = new CapturedLog(Microsoft365EmailSenderProvider.class)) {
            send();
            send();

            // The complete lines, so that nothing else can be in them.
            assertThat(log.lines(), contains(
                    "DEBUG Microsoft 365 accepted an email for delivery (request-id=graph-1 client-request-id="
                            + clientRequestId(1) + ")",
                    "DEBUG Microsoft 365 accepted an email for delivery (request-id=unknown client-request-id="
                            + clientRequestId(2) + ")"));
        }
    }

    @Test
    void warnsOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        realm.put("envelopeFrom", "bounces@example.com");
        issueToken("fake.token.1").respondWith(202, "").respondWith(202, "");

        try (CapturedLog log = new CapturedLog(Microsoft365EmailSenderProvider.class)) {
            send();
            send();

            assertThat(log.lines().stream().filter(line -> line.startsWith("WARN")).toList(),
                    contains("WARN The realm sets an envelope-from address, which is ignored: Exchange Online sets the"
                            + " envelope sender itself, for the mailbox that sends."));
        }
        assertThat(new String(Base64.getDecoder().decode(transport.lastRequest().body())),
                not(containsString("bounces@example.com")));
    }

    private String clientRequestId(int request) {
        return UUID.fromString(transport.request(request).headers().get("client-request-id")).toString();
    }

    private FakeTransport issueToken(String token) {
        return transport.respondWith(200, "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + token
                + "\"}");
    }

    private void send() throws EmailException {
        if (config == null) {
            config = Microsoft365Config.from(new SenderOptions(Microsoft365Config.PROVIDER_ID,
                    Microsoft365Config.SERVICE_NAME, options::get, variable -> null), Clock.systemUTC());
        }
        new Microsoft365EmailSenderProvider(config, transport)
                .send(realm, RECIPIENT, "Réinitialiser", "text body", "<p>html body</p>");
    }

    private String failure() {
        String message = assertThrows(EmailException.class, this::send).getMessage();
        assertThat(message, not(containsString(FAKE_SECRET)));
        assertThat(message, not(containsString("fake.token")));
        return message;
    }
}
