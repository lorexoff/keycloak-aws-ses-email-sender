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
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import jakarta.mail.BodyPart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.github.lorexoff.keycloak.email.google.Fixtures.CALLER_TOKEN;
import static io.github.lorexoff.keycloak.email.google.Fixtures.FROM;
import static io.github.lorexoff.keycloak.email.google.Fixtures.GMAIL_TOKEN;
import static io.github.lorexoff.keycloak.email.google.Fixtures.RECIPIENT;
import static io.github.lorexoff.keycloak.email.google.Fixtures.SENDER;
import static io.github.lorexoff.keycloak.email.google.Fixtures.metadataOptions;
import static io.github.lorexoff.keycloak.email.google.Fixtures.token;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GoogleWorkspaceEmailSenderProviderTest {

    private static final String SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send";
    private static final String ACCEPTED = "{\"id\":\"fake-id\",\"threadId\":\"fake-id\",\"labelIds\":[\"SENT\"]}";

    private final FakeTransport metadata = new FakeTransport();
    private final FakeTransport transport = new FakeTransport();
    private final Fixtures.TestClock clock = new Fixtures.TestClock();
    private final Map<String, String> realm = new HashMap<>(Map.of("from", FROM));

    private GoogleWorkspaceEmailSenderProvider sender;

    @Test
    void postsTheWholeMessageAsTheAuthenticatedUser() throws Exception {
        realm.putAll(Map.of("fromDisplayName", "Società \"Example\", Inc.", "replyTo", "help@example.com",
                "replyToDisplayName", "Help, please", "connectionTimeout", "1500", "timeout", "2500"));
        respondWithToken(GMAIL_TOKEN).respondWith(200, ACCEPTED);

        try (CapturedLog log = new CapturedLog(GoogleWorkspaceEmailSenderProvider.class)) {
            send("text body", "<p>html body</p>");

            assertThat(log.lines(), contains("DEBUG Google Workspace accepted an email for delivery (id=fake-id)"));
        }

        assertThat(transport.requestCount(), is(3));
        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri().toString(), is(SEND_URL));
        assertThat(request.headers(), is(Map.of("Authorization", "Bearer " + GMAIL_TOKEN,
                "Content-Type", "application/json")));
        assertThat(request.connectTimeoutMillis(), is(1500));
        assertThat(request.readTimeoutMillis(), is(2500));

        MimeMessage message = sentMessage();
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress(), is(FROM));
        assertThat(from.getPersonal(), is("Società \"Example\", Inc."));
        InternetAddress replyTo = (InternetAddress) message.getReplyTo()[0];
        assertThat(replyTo.getAddress(), is("help@example.com"));
        assertThat(replyTo.getPersonal(), is("Help, please"));
        assertThat(message.getHeader("To"), is(new String[]{RECIPIENT}));
        assertThat(message.getSubject(), is("Subject è"));
        assertThat(bodies(message), contains("text/plain: text body", "text/html: <p>html body</p>"));
    }

    @Test
    void sendsASingleBodyAndRepliesToTheSender() throws Exception {
        respondWithToken(GMAIL_TOKEN).respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);

        send("text body", null);
        assertThat(bodies(sentMessage()), contains("text/plain: text body"));
        assertThat(sentMessage().getHeader("Reply-To"), is(new String[]{FROM}));

        send(null, "<p>html body</p>");
        assertThat(bodies(sentMessage()), contains("text/html: <p>html body</p>"));
    }

    @Test
    void impersonatesOnlyTheConfiguredSenderWhateverTheRealmFrom() throws Exception {
        respondWithToken(GMAIL_TOKEN).respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);

        realm.put("from", "director@example.com");
        send("text", null);
        assertThat(signedSubject(0), is(SENDER));
        assertThat(((InternetAddress) sentMessage().getFrom()[0]).getAddress(), is("director@example.com"));

        // Another realm's From: the same token, and no request for another one.
        realm.put("from", FROM);
        send("text", null);
        assertThat(((InternetAddress) sentMessage().getFrom()[0]).getAddress(), is(FROM));
        assertThat(transport.lastRequest().headers().get("Authorization"), is("Bearer " + GMAIL_TOKEN));
        assertThat(transport.requestCount(), is(4));
        assertThat(metadata.requestCount(), is(1));
    }

    @Test
    void dropsARefusedTokenAndFailsWithoutSendingAgain() throws Exception {
        respondWithToken("revoked").respondWith(401, error(401, "authError", "Invalid Credentials"));

        assertThat(failure(), is("Google Workspace rejected the message (HTTP 401, authError): Invalid Credentials"));
        assertThat(transport.requestCount(), is(3));

        respondWithToken("renewed").respondWith(200, ACCEPTED);
        send("text", null);
        assertThat(transport.lastRequest().headers().get("Authorization"), is("Bearer renewed"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "400 | badRequest            | Recipient address required | ''",
            "403 | dailyLimitExceeded    | Daily Limit Exceeded       | ''",
            "403 | rateLimitExceeded     | Rate Limit Exceeded        | ' [temporary: try again later]'",
            "403 | userRateLimitExceeded | User Rate Limit Exceeded   | ' [temporary: try again later]'",
            "429 | rateLimitExceeded     | Too many requests          | ' [temporary: try again later]'",
            "500 | backendError          | Backend Error              | ' [temporary: try again later]'",
            "403 | domainPolicy | The domain administrators have disabled Gmail apps. | ' [the Workspace administrator does not let this service account use Gmail: check the domain-wide delegation and the API controls in the Admin console, and that Gmail is on for the sender]'"})
    void reportsEachDocumentedError(int status, String reason, String text, String remark) {
        respondWithToken(GMAIL_TOKEN).respondWith(status, error(status, reason, text));

        assertThat(failure(), is("Google Workspace rejected the message (HTTP " + status + ", " + reason + "): " + text
                + remark));
        assertThat(transport.requestCount(), is(3));
    }

    @Test
    void reportsTheStatusWhenTheBodyExplainsNothing() {
        respondWithToken(GMAIL_TOKEN).respondWith(502, "<html>Bad Gateway</html>").respondWith(429, "")
                .respondWith(403, "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\"}}").respondWith(400, "[]");

        assertThat(failure(), is("Google Workspace rejected the message (HTTP 502) [temporary: try again later]"));
        assertThat(failure(), is("Google Workspace rejected the message (HTTP 429) [temporary: try again later]"));
        assertThat(failure(), is("Google Workspace rejected the message (HTTP 403, PERMISSION_DENIED)"));
        assertThat(failure(), is("Google Workspace rejected the message (HTTP 400)"));
    }

    @Test
    void redactsTheRecipientInAnErrorAndLogsNothing() {
        respondWithToken(GMAIL_TOKEN).respondWith(400, error(400, "invalidArgument", "Invalid To header: " + RECIPIENT));

        try (CapturedLog log = new CapturedLog(GoogleWorkspaceEmailSenderProvider.class)) {
            assertThat(failure(), is("Google Workspace rejected the message (HTTP 400, invalidArgument): Invalid To"
                    + " header: <address redacted>"));
            assertThat(log.lines(), is(List.of()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "<html>ok</html>", "{\"id\":\"\"}"})
    void acceptsASuccessWithoutAnId(String body) throws Exception {
        respondWithToken(GMAIL_TOKEN).respondWith(200, body);

        try (CapturedLog log = new CapturedLog(GoogleWorkspaceEmailSenderProvider.class)) {
            send("text", null);

            assertThat(log.lines(), contains("DEBUG Google Workspace accepted an email for delivery (id=unknown)"));
        }
    }

    @Test
    void failsWhenASuccessCarriesAnError() {
        respondWithToken(GMAIL_TOKEN).respondWith(200, error(400, "badRequest", "Refused"));

        assertThat(failure(), is("Google Workspace rejected the message (HTTP 200, badRequest): Refused"));
    }

    @Test
    void doesNotSendAgainAfterALostConnection() {
        respondWithToken(GMAIL_TOKEN).failWith(new IOException("Read timed out"));

        assertThat(failure(), is("Could not reach Google Workspace at gmail.googleapis.com: Read timed out"));
        assertThat(transport.requestCount(), is(3));
    }

    @Test
    void warnsOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        realm.put("envelopeFrom", "bounces@example.com");
        respondWithToken(GMAIL_TOKEN).respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);

        try (CapturedLog log = new CapturedLog(GoogleWorkspaceEmailSenderProvider.class)) {
            send("text", null);
            send("text", null);

            List<String> warnings = log.lines().stream().filter(line -> line.startsWith("WARN")).toList();
            assertThat(warnings, contains("WARN The realm sets an envelope-from address, which is ignored: the"
                    + " Gmail API has no parameter for it, and Gmail chooses the envelope sender for the Workspace user that"
                    + " sends the message."));
            assertThat(log.lines().toString(), not(containsString("bounces@example.com")));
        }
    }

    @Test
    void refreshesTheTokenBeforeItExpires() throws Exception {
        respondWithToken("first").respondWith(200, ACCEPTED);
        send("text", null);
        clock.advance(Duration.ofMinutes(56));
        respondWithToken("second").respondWith(200, ACCEPTED);

        send("text", null);

        assertThat(transport.lastRequest().headers().get("Authorization"), is("Bearer second"));
    }

    /** Queues what it takes to get {@code token} with the metadata server's identity. */
    private FakeTransport respondWithToken(String token) {
        metadata.respondWith(200, token(CALLER_TOKEN));
        return transport.respondWith(200, "{\"keyId\":\"1\",\"signedJwt\":\"fake.signed.jwt\"}").respondWith(200, token(token));
    }

    private static String error(int code, String reason, String message) {
        return "{\"error\":{\"code\":" + code + ",\"message\":\"" + message + "\",\"errors\":[{\"domain\":\"global\","
                + "\"reason\":\"" + reason + "\",\"message\":\"" + message + "\"}]}}";
    }

    private void send(String text, String html) throws EmailException {
        if (sender == null) {
            sender = new GoogleWorkspaceEmailSenderProvider(Fixtures.config(metadataOptions(), metadata, clock), transport);
        }
        sender.send(realm, RECIPIENT, "Subject è", text, html);
    }

    private String failure() {
        return assertThrows(EmailException.class, () -> send("text", null)).getMessage();
    }

    /** The user that the signJwt request at {@code index} asks to impersonate. */
    private String signedSubject(int index) throws IOException {
        JsonNode body = JsonSerialization.mapper.readTree(transport.request(index).bodyAsString());
        return JsonSerialization.mapper.readTree(body.get("payload").textValue()).get("sub").textValue();
    }

    private MimeMessage sentMessage() throws Exception {
        JsonNode body = JsonSerialization.mapper.readTree(transport.lastRequest().bodyAsString());
        String raw = body.get("raw").textValue();
        assertThat(body, is(JsonSerialization.mapper.readTree("{\"raw\":\"" + raw + "\"}")));
        // The URL-safe alphabet, without padding.
        assertThat(raw.matches("[A-Za-z0-9_-]+"), is(true));
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getUrlDecoder().decode(raw)));
    }

    private static List<String> bodies(MimeMessage message) throws Exception {
        MimeMultipart multipart = (MimeMultipart) message.getContent();
        List<String> bodies = new ArrayList<>();
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            bodies.add(part.getContentType().split(";")[0] + ": " + part.getContent());
        }
        return bodies;
    }
}
