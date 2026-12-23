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

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ResendEmailSenderProviderTest {

    private static final String API_KEY = "re_test_not_a_real_key";
    private static final String RECIPIENT = "user@example.com";
    private static final String ACCEPTED = "{\"id\":\"49a3999c-0ce1-4ea6-ab68-afcd6dc2e794\"}";

    private final FakeTransport transport = new FakeTransport();
    private final Map<String, String> realm = new HashMap<>(Map.of("from", "noreply@example.com"));
    private final ResendEmailSenderProvider sender = new ResendEmailSenderProvider(
            new ResendConfig(new Secret(API_KEY), URI.create("https://api.resend.com"), new Timeouts(1000, 2000)),
            transport);

    @Test
    void sendsOneRequestWithBothBodies() throws Exception {
        transport.respondWith(200, ACCEPTED);

        try (CapturedLog log = new CapturedLog(ResendEmailSenderProvider.class)) {
            sender.send(realm, RECIPIENT, "Reset password", "plain", "<p>html</p>");

            assertThat(log.lines(), contains(
                    "DEBUG Resend accepted an email for delivery (id=49a3999c-0ce1-4ea6-ab68-afcd6dc2e794)"));
        }

        assertThat(transport.requestCount(), is(1));
        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri(), is(URI.create("https://api.resend.com/emails")));
        Map<String, String> headers = new HashMap<>(request.headers());
        UUID.fromString(headers.remove("Idempotency-Key"));
        assertThat(headers, is(Map.of("Authorization", "Bearer " + API_KEY,
                "User-Agent", "keycloak-email-sender-resend", "Content-Type", "application/json")));
        assertThat(body(), is(json("""
                {"from":"noreply@example.com","to":["user@example.com"],"reply_to":"noreply@example.com",
                 "subject":"Reset password","html":"<p>html</p>","text":"plain"}""")));
    }

    @Test
    void sendsNoHtmlFieldForATextOnlyEmail() throws Exception {
        transport.respondWith(200, ACCEPTED);

        sender.send(realm, RECIPIENT, "S", "plain", null);

        assertThat(body(), is(json("""
                {"from":"noreply@example.com","to":["user@example.com"],"reply_to":"noreply@example.com",
                 "subject":"S","text":"plain"}""")));
    }

    @Test
    void sendsAnEmptyTextSoThatResendGeneratesNone() throws Exception {
        transport.respondWith(200, ACCEPTED);

        sender.send(realm, RECIPIENT, "S", null, "<p>html</p>");

        assertThat(body(), is(json("""
                {"from":"noreply@example.com","to":["user@example.com"],"reply_to":"noreply@example.com",
                 "subject":"S","html":"<p>html</p>","text":""}""")));
    }

    @Test
    void quotesDisplayNamesAndKeepsThemUnencoded() throws Exception {
        transport.respondWith(200, ACCEPTED);
        realm.put("fromDisplayName", "Acme, \"Login\"");
        realm.put("replyTo", "help@example.com");
        realm.put("replyToDisplayName", "Équipe Sécurité");

        sender.send(realm, RECIPIENT, "S", "plain", null);

        assertThat(body().get("from").asText(), is("\"Acme, \\\"Login\\\"\" <noreply@example.com>"));
        assertThat(body().get("reply_to").asText(), is("Équipe Sécurité <help@example.com>"));
    }

    @Test
    void usesANewIdempotencyKeyForEveryEmail() throws Exception {
        transport.respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);

        sender.send(realm, RECIPIENT, "S", "plain", null);
        sender.send(realm, RECIPIENT, "S", "plain", null);

        assertThat(transport.request(0).headers().get("Idempotency-Key"),
                is(not(transport.request(1).headers().get("Idempotency-Key"))));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            200 | {}
            200 | ''
            200 | <html>ok</html>
            """)
    void doesNotFailAnAcceptedEmailWithoutAnId(int status, String response) throws Exception {
        transport.respondWith(status, response);

        try (CapturedLog log = new CapturedLog(ResendEmailSenderProvider.class)) {
            sender.send(realm, RECIPIENT, "S", "plain", null);

            assertThat(log.lines(), contains("DEBUG Resend accepted an email for delivery (id=unknown)"));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            400 | validation_error              | ''
            400 | invalid_idempotency_key       | ''
            401 | missing_api_key               | ''
            401 | validation_error              | ''
            403 | validation_error              | ''
            403 | suspended_api_key             | ''
            409 | concurrent_idempotent_requests| ''
            409 | invalid_idempotent_request    | ''
            422 | missing_required_field        | ''
            429 | rate_limit_exceeded           | ' [temporary: the same email can succeed later]'
            429 | daily_quota_exceeded          | ' [the account''s sending quota is used up]'
            429 | monthly_quota_exceeded        | ' [the account''s sending quota is used up]'
            500 | application_error             | ' [temporary: the same email can succeed later]'
            503 | service_unavailable           | ' [temporary: the same email can succeed later]'
            """)
    void reportsEveryDocumentedError(int status, String name, String suffix) {
        transport.respondWith(status,
                "{\"statusCode\":" + status + ",\"name\":\"" + name + "\",\"message\":\"Why it failed.\"}");

        assertThat(failure(), is("Resend rejected the message (HTTP " + status + ", " + name + "): Why it failed."
                + suffix));
        assertThat(transport.requestCount(), is(1));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            403 | <html>error code: 1010</html> | ''
            502 | <html>Bad gateway</html>      | ' [temporary: the same email can succeed later]'
            429 | ''                            | ' [temporary: the same email can succeed later]'
            302 | ''                            | ''
            """)
    void keepsTheStatusOfAnUnparseableError(int status, String response, String suffix) {
        transport.respondWith(status, response);

        assertThat(failure(), is("Resend rejected the message (HTTP " + status + ")" + suffix));
    }

    @Test
    void keepsSecretsAndRecipientsOutOfMessagesAndLogs() {
        transport.respondWith(403, "{\"name\":\"validation_error\",\"message\":\"Cannot send to "
                + RECIPIENT + ".\"}");

        try (CapturedLog log = new CapturedLog(ResendEmailSenderProvider.class)) {
            String message = failure();

            assertThat(message, is("Resend rejected the message (HTTP 403, validation_error):"
                    + " Cannot send to <address redacted>."));
            assertThat(log.lines(), contains("WARN Resend refused an email: status=403 error=validation_error"));
        }
    }

    @Test
    void reportsAnUnreachableApiWithoutSendingAgain() {
        transport.failWith(new IOException("Read timed out"));

        assertThat(failure(), containsString("Could not reach Resend at api.resend.com: Read timed out"));
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void saysOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        transport.respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);
        realm.put("envelopeFrom", "bounce@example.com");

        try (CapturedLog log = new CapturedLog(ResendEmailSenderProvider.class)) {
            sender.send(realm, RECIPIENT, "S", "plain", null);
            sender.send(realm, RECIPIENT, "S", "plain", null);

            assertThat(log.lines().stream().filter(line -> line.startsWith("WARN")).toList(), is(List.of(
                    "WARN The realm sets an envelope-from address, which is ignored: Resend sets the envelope"
                            + " sender itself, from the return path of the verified domain.")));
        }
    }

    private String failure() {
        return assertThrows(EmailException.class, () -> sender.send(realm, RECIPIENT, "S", "plain", null))
                .getMessage();
    }

    private JsonNode body() {
        return json(transport.lastRequest().bodyAsString());
    }

    private static JsonNode json(String text) {
        try {
            return JsonSerialization.mapper.readTree(text);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
