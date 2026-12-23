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

import java.nio.charset.StandardCharsets;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class GraphErrorResponseTest {

    private static final String NOT_ALLOWED = " [the application may not send from this mailbox: check its Mail.Send"
            + " permission, or the scope of its role assignment in Exchange Online, where a change takes up to two"
            + " hours]";
    private static final String NO_MAILBOX = " [the sender must be a mailbox hosted in Exchange Online]";

    @Test
    void readsTheDocumentedError() {
        assertThat(describe(400, Map.of(), "{\"error\":{\"code\":\"badRequest\",\"message\":\"Uploaded fragment overlaps"
                        + " with existing data.\",\"innerError\":{\"code\":\"invalidRange\",\"request-id\":\"inner-1\","
                        + "\"date\":\"2026-01-01T00:00:00\"}}}"),
                is("Microsoft 365 rejected the message (HTTP 400, badRequest): Uploaded fragment overlaps with existing"
                        + " data. [request-id: inner-1]"));
    }

    @Test
    void acceptsTheOtherSpellingOfTheInnerError() {
        assertThat(describe(400, Map.of(), "{\"error\":{\"code\":\"badRequest\",\"message\":\"No.\","
                        + "\"innererror\":{\"request-id\":\"inner-2\"},\"details\":[]}}"),
                is("Microsoft 365 rejected the message (HTTP 400, badRequest): No. [request-id: inner-2]"));
    }

    @Test
    void prefersTheRequestIdOfTheHeader() {
        assertThat(describe(400, Map.of("Request-Id", "header-1"),
                        "{\"error\":{\"code\":\"x\",\"innerError\":{\"request-id\":\"inner-1\"}}}"),
                is("Microsoft 365 rejected the message (HTTP 400, x) [request-id: header-1]"));
    }

    @Test
    void explainsAFromAddressThatTheMailboxMayNotUse() {
        assertThat(describe(403, Map.of(), error("ErrorSendAsDenied", "The user account which was used to submit this"
                        + " request does not have the right to send mail on behalf of the specified sending account.")),
                is("Microsoft 365 rejected the message (HTTP 403, ErrorSendAsDenied): The user account which was used to"
                        + " submit this request does not have the right to send mail on behalf of the specified sending"
                        + " account. [the sending mailbox may not send as the realm's From address: use an address of"
                        + " the sending mailbox as From, or allow the mailbox to send as that address]"));
    }

    @Test
    void explainsAMissingPermission() {
        assertThat(describe(403, Map.of(), error("ErrorAccessDenied", "Access is denied.")),
                is("Microsoft 365 rejected the message (HTTP 403, ErrorAccessDenied): Access is denied." + NOT_ALLOWED));
        assertThat("whatever the code is", describe(403, Map.of(), ""),
                is("Microsoft 365 rejected the message (HTTP 403)" + NOT_ALLOWED));
    }

    @ParameterizedTest
    @CsvSource({"404, MailboxNotEnabledForRESTAPI", "404, MailboxNotSupportedForRESTAPI", "404, ErrorInvalidUser",
            "400, MailboxNotEnabledForRESTAPI"})
    void explainsAMailboxThatIsNotInTheCloud(int status, String code) {
        assertThat(describe(status, Map.of(), error(code, "No mailbox.")), is("Microsoft 365 rejected the message (HTTP "
                + status + ", " + code + "): No mailbox." + NO_MAILBOX));
    }

    @Test
    void marksWhatIsTemporary() {
        assertThat(describe(429, Map.of(), error("ApplicationThrottled", "Too many requests.")),
                is("Microsoft 365 rejected the message (HTTP 429, ApplicationThrottled): Too many requests. [temporary:"
                        + " the mailbox or the application exceeded a sending or request limit]"));
        assertThat(describe(503, Map.of("request-id", "r-1"), "<html><body>Service Unavailable</body></html>"),
                is("Microsoft 365 rejected the message (HTTP 503) [temporary: the failure is on the side of Microsoft"
                        + " 365] [request-id: r-1]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>401</html>", "null", "[]", "{}", "{\"error\":\"text\"}", "{\"error\":null}",
            "{\"error\":{\"code\":\" \",\"message\":null,\"innerError\":\"text\"}}"})
    void givesTheStatusWhateverTheBodyIs(String body) {
        assertThat(describe(401, Map.of(), body), is("Microsoft 365 rejected the message (HTTP 401)"));
    }

    @Test
    void keepsAddressesAndLineBreaksOutOfEveryPart() {
        assertThat(describe(400, Map.of("request-id", "a\nuser@example.com"),
                        error("Error\\nuser@example.com", "The user 'user@example.com'\\r\\nis invalid.")),
                is("Microsoft 365 rejected the message (HTTP 400, Error <address redacted>): The user '<address"
                        + " redacted>' is invalid. [request-id: a <address redacted>]"));
    }

    private static String error(String code, String message) {
        return "{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}";
    }

    private static String describe(int status, Map<String, String> headers, String body) {
        return GraphErrorResponse.parse(new TransportResponse(status, headers, body.getBytes(StandardCharsets.UTF_8)))
                .describe();
    }
}
