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
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PostmarkEmailSenderProviderTest {

    private static final String TOKEN = "fake-server-token-not-real";
    private static final String RECIPIENT = "user@example.com";
    private static final String ACCEPTED = "{\"To\":\"user@example.com\",\"SubmittedAt\":\"2026-01-01T00:00:00Z\","
            + "\"MessageID\":\"b7bc2f4a-e38e-4336-af7d-e6c392c2f817\",\"ErrorCode\":0,\"Message\":\"OK\"}";

    private final FakeTransport transport = new FakeTransport();
    private final PostmarkEmailSenderProvider provider = new PostmarkEmailSenderProvider(
            PostmarkConfig.from(new SenderOptions("postmark", "Postmark", Map.of("server-token", TOKEN)::get,
                    name -> null)), transport);

    private static Map<String, String> realm() {
        return new LinkedHashMap<>(Map.of("from", "noreply@example.com"));
    }

    private void send(Map<String, String> realm, String text, String html) throws EmailException {
        provider.send(realm, RECIPIENT, "Reset your password", text, html);
    }

    private static Map<String, Object> expected(String from, String replyTo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("From", from);
        body.put("To", RECIPIENT);
        body.put("ReplyTo", replyTo);
        body.put("Subject", "Reset your password");
        body.put("MessageStream", "outbound");
        body.put("TrackOpens", false);
        body.put("TrackLinks", "None");
        return body;
    }

    private void assertBody(Map<String, Object> body) throws IOException {
        JsonNode expected = JsonSerialization.mapper.valueToTree(body);
        assertThat(JsonSerialization.mapper.readTree(transport.lastRequest().body()),
                is(expected));
    }

    @Test
    void sendsOneRequestWithBothBodies() throws Exception {
        transport.respondWith(200, ACCEPTED);

        send(realm(), "plain", "<p>html</p>");

        assertThat(transport.requestCount(), is(1));
        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri(), is(URI.create("https://api.postmarkapp.com/email")));
        assertThat(request.headers(), is(Map.of("Accept", "application/json", "Content-Type", "application/json",
                "X-Postmark-Server-Token", TOKEN)));
        Map<String, Object> body = expected("noreply@example.com", "noreply@example.com");
        body.put("TextBody", "plain");
        body.put("HtmlBody", "<p>html</p>");
        assertBody(body);
    }

    @Test
    void sendsOnlyTheBodiesThatExist() throws Exception {
        transport.respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);
        Map<String, Object> body = expected("noreply@example.com", "noreply@example.com");

        send(realm(), "plain", null);
        body.put("TextBody", "plain");
        assertBody(body);

        send(realm(), null, "<p>html</p>");
        body.remove("TextBody");
        body.put("HtmlBody", "<p>html</p>");
        assertBody(body);
    }

    @Test
    void quotesDisplayNamesAndKeepsNonAsciiReadable() throws Exception {
        transport.respondWith(200, ACCEPTED);
        Map<String, String> realm = realm();
        realm.put("fromDisplayName", "Müller, \"Ops\"");
        realm.put("replyTo", "support@example.com");
        realm.put("replyToDisplayName", "Équipe Üben");

        send(realm, "plain", null);

        Map<String, Object> body = expected("\"Müller, \\\"Ops\\\"\" <noreply@example.com>",
                "Équipe Üben <support@example.com>");
        body.put("TextBody", "plain");
        assertBody(body);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "401|10|check that server-token is the Server API token of the sending server, not an account token",
        "422|300|check the realm's From and Reply to settings",
        "422|406|the recipient is suppressed: reactivate the address under Suppressions of the message stream",
        "422|412|the account is pending approval: until then it can only send to the From domain",
        "422|413|the account is not approved to send: contact Postmark",
        "422|1235|the message-stream option names a stream that the server does not have",
        "413|413|the message is larger than Postmark accepts",
        "429|429|temporary: try again later",
        "500|101|temporary: try again later",
        "503|100|temporary: try again later",
        // A refusal inside a 200.
        "200|406|the recipient is suppressed: reactivate the address under Suppressions of the message stream",
    })
    void reportsARefusalWithWhatToDo(int status, int code, String advice) {
        transport.respondWith(status, "{\"ErrorCode\":" + code + ",\"Message\":\"Nope.\"}");

        EmailException failure = assertThrows(EmailException.class, () -> send(realm(), "plain", null));

        assertThat(failure.getMessage(), is("Postmark rejected the message (HTTP " + status + ", " + code
                + "): Nope. [" + advice + "]"));
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void reportsAnUnknownCodeWithoutAdvice() {
        transport.respondWith(422, "{\"ErrorCode\":402,\"Message\":\"Invalid JSON\"}");

        assertThat(assertThrows(EmailException.class, () -> send(realm(), "plain", null)).getMessage(),
                is("Postmark rejected the message (HTTP 422, 402): Invalid JSON"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html><body>Bad gateway</body></html>", "", "[]"})
    void keepsTheStatusWhenTheBodyCannotBeRead(String answer) {
        transport.respondWith(502, answer);

        assertThat(assertThrows(EmailException.class, () -> send(realm(), "plain", null)).getMessage(),
                is("Postmark rejected the message (HTTP 502) [temporary: try again later]"));
    }

    @Test
    void neverShowsTheTokenOrTheRecipient() {
        transport.respondWith(422, "{\"ErrorCode\":406,\"Message\":\"Inactive recipient: user@example.com\"}");
        try (CapturedLog log = new CapturedLog(PostmarkEmailSenderProvider.class)) {
            EmailException failure = assertThrows(EmailException.class, () -> send(realm(), "plain", null));

            String everything = failure.getMessage() + log.lines();
            assertThat(everything, containsString("406"));
            assertThat(everything, not(containsString(RECIPIENT)));
            assertThat(everything, not(containsString(TOKEN)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "", "<html>ok</html>", "{\"ErrorCode\":0}"})
    void logsAnUnknownIdRatherThanFailingAnAcceptedEmail(String answer) throws Exception {
        transport.respondWith(200, answer);
        try (CapturedLog log = new CapturedLog(PostmarkEmailSenderProvider.class)) {
            send(realm(), "plain", null);

            assertThat(log.lines().toString(), containsString("messageId=unknown"));
        }
    }

    @Test
    void warnsOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        transport.respondWith(200, ACCEPTED).respondWith(200, ACCEPTED);
        Map<String, String> realm = realm();
        realm.put("envelopeFrom", "bounce@example.com");
        try (CapturedLog log = new CapturedLog(PostmarkEmailSenderProvider.class)) {
            send(realm, "plain", null);
            send(realm, "plain", null);

            List<String> warnings = log.lines().stream().filter(line -> line.startsWith("WARN ")).toList();
            assertThat(warnings.size(), is(1));
            assertThat(warnings, hasItem(containsString("envelope-from")));
            assertThat(log.lines().toString(), not(containsString("bounce@example.com")));
        }
        assertThat(transport.lastRequest().bodyAsString(), not(containsString("bounce@example.com")));
    }
}
