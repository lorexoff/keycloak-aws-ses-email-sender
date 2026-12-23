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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SendGridEmailSenderProviderTest {

    private static final String API_KEY = "SG.fake-test-key";
    private static final String RECIPIENT = "user@example.com";

    private static final String TRACKING_OFF = "\"tracking_settings\":{"
            + "\"click_tracking\":{\"enable\":false,\"enable_text\":false},\"open_tracking\":{\"enable\":false},"
            + "\"subscription_tracking\":{\"enable\":false},\"ganalytics\":{\"enable\":false}},"
            + "\"mail_settings\":{\"footer\":{\"enable\":false}}";

    private final FakeTransport transport = new FakeTransport();
    private final Map<String, String> realm = new HashMap<>(Map.of("from", "noreply@example.org"));

    @Test
    void sendsBothBodiesWithTheSenderAsReplyTo() throws Exception {
        transport.respondWith(202, "");

        send("text", "<p>html</p>");

        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri().toString(), is("https://api.sendgrid.com/v3/mail/send"));
        assertThat(request.headers(), is(Map.of("Authorization", "Bearer " + API_KEY,
                "Content-Type", "application/json")));
        assertBody("{\"from\":{\"email\":\"noreply@example.org\"},\"reply_to\":{\"email\":\"noreply@example.org\"},"
                + "\"personalizations\":[{\"to\":[{\"email\":\"user@example.com\"}]}],\"subject\":\"Subject\","
                + "\"content\":[{\"type\":\"text/plain\",\"value\":\"text\"},"
                + "{\"type\":\"text/html\",\"value\":\"<p>html</p>\"}]," + TRACKING_OFF + "}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Example, Inc.", "The \"Best\" Team", "Società Ünï 日本"})
    void sendsDisplayNamesAsTheyAre(String name) throws Exception {
        realm.put("fromDisplayName", name);
        realm.put("replyTo", "help@example.org");
        realm.put("replyToDisplayName", name + " help");
        transport.respondWith(202, "");

        send("text", null);

        String quoted = JsonSerialization.writeValueAsString(name);
        String quotedReply = JsonSerialization.writeValueAsString(name + " help");
        assertBody("{\"from\":{\"email\":\"noreply@example.org\",\"name\":" + quoted + "},"
                + "\"reply_to\":{\"email\":\"help@example.org\",\"name\":" + quotedReply + "},"
                + "\"personalizations\":[{\"to\":[{\"email\":\"user@example.com\"}]}],\"subject\":\"Subject\","
                + "\"content\":[{\"type\":\"text/plain\",\"value\":\"text\"}]," + TRACKING_OFF + "}");
    }

    @Test
    void sendsOnlyTheHtmlBodyWhenThereIsNoText() throws Exception {
        transport.respondWith(202, "");

        send(null, "<p>html</p>");

        assertThat(JsonSerialization.mapper.readTree(transport.lastRequest().body()).get("content"),
                is(JsonSerialization.mapper.readTree("[{\"type\":\"text/html\",\"value\":\"<p>html</p>\"}]")));
    }

    @Test
    void logsTheMessageIdAndAcceptsItsAbsence() throws Exception {
        transport.respondWith(202, Map.of("x-message-id", "abc123"), "").respondWith(202, "");

        try (CapturedLog sender = new CapturedLog(SendGridEmailSenderProvider.class)) {
            send("text", null);
            send("text", null);

            assertThat(sender.lines(), contains(
                    "DEBUG SendGrid accepted an email for delivery (messageId=abc123)",
                    "DEBUG SendGrid accepted an email for delivery (messageId=unknown)"));
        }
    }

    @Test
    void warnsOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        realm.put("envelopeFrom", "bounce@example.org");
        transport.respondWith(202, "").respondWith(202, "");

        try (CapturedLog log = new CapturedLog(SendGridEmailSenderProvider.class)) {
            send("text", null);
            send("text", null);

            assertThat(log.lines().stream().filter(line -> line.startsWith("WARN")).toList(), contains(
                    "WARN The realm sets an envelope-from address, which is ignored: SendGrid sets the envelope"
                            + " sender itself, from the authenticated domain, and receives the bounces."));
        }
        assertThat(transport.lastRequest().bodyAsString(), not(containsString("bounce@example.org")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "400|{\"errors\":[{\"message\":\"Bad value.\",\"field\":\"from.email\",\"help\":null}],\"id\":\"e1\"}"
                    + "|SendGrid rejected the message (HTTP 400): from.email: Bad value. [error-id: e1]",
            "401|{\"errors\":[{\"message\":\"The provided authorization grant is invalid\",\"field\":null}]}"
                    + "|SendGrid rejected the message (HTTP 401): The provided authorization grant is invalid",
            "403|{\"errors\":[{\"message\":\"one\"},{\"message\":\"two user@example.com\\nnext\"}]}"
                    + "|SendGrid rejected the message (HTTP 403): one; two <address redacted> next",
            "404|{}|SendGrid rejected the message (HTTP 404)",
            "405|''|SendGrid rejected the message (HTTP 405)",
            "413|<html>too large</html>|SendGrid rejected the message (HTTP 413)",
            "429|{\"errors\":[{\"field\":null,\"message\":\"too many requests\"}]}"
                    + "|SendGrid rejected the message (HTTP 429): too many requests [temporary: try again later]",
            "500|''|SendGrid rejected the message (HTTP 500) [temporary: try again later]",
            "503|<html>unavailable</html>|SendGrid rejected the message (HTTP 503) [temporary: try again later]"
    })
    void reportsARefusalOnceWithoutSecretsOrRecipients(int status, String body, String expected) {
        transport.respondWith(status, body);

        try (CapturedLog log = new CapturedLog(SendGridEmailSenderProvider.class)) {
            EmailException failure = assertThrows(EmailException.class, () -> send("text", null));

            assertThat(failure.getMessage(), is(expected));
            assertThat(log.lines(), hasSize(1));
            assertThat(log.lines().get(0), not(containsString(RECIPIENT)));
            assertThat(log.lines().get(0), not(containsString(API_KEY)));
        }
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void doesNotResendWhenTheServiceCannotBeReached() {
        transport.failWith(new IOException("Read timed out"));

        EmailException failure = assertThrows(EmailException.class, () -> send("text", null));

        assertThat(failure.getMessage(), is("Could not reach SendGrid at api.sendgrid.com: Read timed out"));
        assertThat(transport.requestCount(), is(1));
    }

    private void send(String textBody, String htmlBody) throws EmailException {
        SendGridConfig config = SendGridConfig.from(new SenderOptions("sendgrid", "SendGrid",
                Map.of("api-key", API_KEY)::get, variable -> null));
        new SendGridEmailSenderProvider(config, transport).send(realm, RECIPIENT, "Subject", textBody, htmlBody);
    }

    private void assertBody(String expected) throws IOException {
        assertThat(JsonSerialization.mapper.readTree(transport.lastRequest().body()),
                is(JsonSerialization.mapper.readTree(expected)));
    }
}
