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

package io.github.lorexoff.keycloak.email.core;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccessTokenTest {

    private static final String SERVER = "Example ID";
    private static final URI TOKEN_ENDPOINT = URI.create("https://login.example.com/token");
    private static final Timeouts TIMEOUTS = new Timeouts(1000, 2000);

    private final FakeTransport transport = new FakeTransport();
    private final Map<String, String> form = new LinkedHashMap<>(Map.of("client_assertion", "assertion-secret"));

    @Test
    void postsTheFormAndReadsTheToken() throws Exception {
        transport.respondWith(200, "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"token-secret\"}");

        AccessToken token = request();

        assertThat(token.bearer(), is("Bearer token-secret"));
        assertThat(token.lifetime(), is(Duration.ofSeconds(3599)));
        assertThat(token.toString(), not(containsString("token-secret")));
        assertThat(transport.lastRequest().uri(), is(TOKEN_ENDPOINT));
        assertThat(transport.lastRequest().bodyAsString(), is("client_assertion=assertion-secret"));
        assertThat(transport.lastRequest().readTimeoutMillis(), is(2000));
    }

    @Test
    void readsALifetimeSentAsAString() throws Exception {
        transport.respondWith(200, "{\"expires_in\":\"86399\",\"access_token\":\"token-secret\"}");

        assertThat(request().lifetime(), is(Duration.ofSeconds(86399)));
    }

    /** Added to the current time as it is, it would overflow. */
    @Test
    void boundsAnAbsurdLifetime() throws Exception {
        transport.respondWith(200, "{\"expires_in\":" + Long.MAX_VALUE + ",\"access_token\":\"token-secret\"}");

        assertThat(request().lifetime(), is(Duration.ofDays(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "<html>token-secret</html>",
            "{\"access_token\":\"token-secret\"}",
            "{\"access_token\":\"token-secret\",\"expires_in\":0}",
            "{\"access_token\":\"token-secret\",\"expires_in\":\"soon\"}",
            "{\"access_token\":\"\",\"expires_in\":3600}",
            "{\"access_token\":\"token-secret\\r\\nX: 1\",\"expires_in\":3600}"})
    void refusesAnUnusableAnswerWithoutQuotingIt(String body) {
        transport.respondWith(200, body);

        String message = failure();

        assertThat(message, containsString("Example ID returned"));
        assertThat(message, not(containsString("token-secret")));
    }

    @Test
    void reducesARefusalToWhatHelpsAnAdministrator() {
        transport.respondWith(400, "{\"error\":\"invalid_client\",\"error_description\":\"X700: No matching identity"
                + " found. Trace ID: 1234 Correlation ID: 5678 Timestamp: 2026-12-23\",\"error_codes\":[700],"
                + "\"trace_id\":\"1234\"}");

        assertThat(failure(), is("Example ID refused to issue an access token (HTTP 400, invalid_client):"
                + " X700: No matching identity found. [trace id: 1234]"));
    }

    @Test
    void reportsTheStatusWhenTheRefusalIsNotJson() {
        transport.respondWith(502, "<html>Bad gateway</html>");

        assertThat(failure(), is("Example ID refused to issue an access token (HTTP 502)"));
    }

    @Test
    void neverRepeatsACredentialThatTheServerEchoes() {
        form.put("client_secret", "client-secret");
        form.put("assertion", "jwt-secret");
        form.put("subject_token", "subject-secret");
        transport.respondWith(401, "{\"error\":\"bad client-secret\",\"error_description\":\"assertion-secret, jwt-secret"
                + " and subject-secret of admin@example.com\\nare wrong\",\"trace_id\":\"jwt-secret\"}");

        String message = failure();

        assertThat(message, not(containsString("-secret")));
        assertThat(message, is("Example ID refused to issue an access token (HTTP 401, bad <redacted>): <redacted>,"
                + " <redacted> and <redacted> of <address redacted> are wrong [trace id: <redacted>]"));
    }

    private AccessToken request() throws EmailException {
        return AccessToken.request(SERVER, transport, TOKEN_ENDPOINT, form, TIMEOUTS);
    }

    private String failure() {
        return assertThrows(EmailException.class, this::request).getMessage();
    }
}
