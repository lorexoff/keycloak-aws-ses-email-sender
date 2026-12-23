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

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** How a request is built, what a response is read as, and what either of them prints. */
class TransportMessagesTest {

    private static final URI ENDPOINT = URI.create("https://api.example.com/v1/send?token=query-secret");
    private static final Timeouts TIMEOUTS = new Timeouts(1000, 2000);

    @Test
    void postsJsonAsUtf8() throws Exception {
        TransportRequest request = TransportRequest.postJson(ENDPOINT, Map.of("Authorization", "Bearer key"),
                Map.of("subject", "è \"così\"\r\n"), TIMEOUTS);

        assertThat(request.method(), is("POST"));
        assertThat(request.uri(), is(ENDPOINT));
        assertThat(request.headers(), is(Map.of("Authorization", "Bearer key", "Content-Type", "application/json")));
        assertThat(request.bodyAsString(), is("{\"subject\":\"è \\\"così\\\"\\r\\n\"}"));
        assertThat(request.connectTimeoutMillis(), is(1000));
        assertThat(request.readTimeoutMillis(), is(2000));
    }

    @Test
    void postsAFormInOrderAndEncoded() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "client_credentials");
        form.put("scope", "https://example.com/.default openid");
        form.put("client secret", "a+b&c=d%è");

        TransportRequest request = TransportRequest.postForm(ENDPOINT, Map.of(), form, TIMEOUTS);

        assertThat(request.headers(), is(Map.of("Content-Type", "application/x-www-form-urlencoded")));
        assertThat(request.bodyAsString(), is("grant_type=client_credentials"
                + "&scope=https%3A%2F%2Fexample.com%2F.default+openid&client+secret=a%2Bb%26c%3Dd%25%C3%A8"));
    }

    /** A record prints every component, and these two hold API keys, tokens and password reset links. */
    @Test
    void printNeitherHeadersNorBodyNorQuery() throws Exception {
        assertThat(TransportRequest.postJson(ENDPOINT, Map.of("Authorization", "Bearer key"), Map.of("a", "b"), TIMEOUTS)
                .toString(), is("POST https://api.example.com/v1/send"));
        assertThat(new TransportResponse(200, Map.of("Set-Cookie", "secret"),
                "{\"access_token\":\"secret\"}".getBytes(StandardCharsets.UTF_8)).toString(), is("HTTP 200"));
    }

    @Test
    void readsAJsonBodyAndToleratesAnythingElse() {
        assertThat(response("{\"id\":\"42\"}").json().path("id").asText(), is("42"));
        assertThat(response("<html>502</html>").json().isMissingNode(), is(true));
        assertThat(response("").json().isMissingNode(), is(true));
    }

    @Test
    void saysWhichHostCouldNotBeReached() throws Exception {
        IOException cause = new IOException("Connection refused");
        FakeTransport transport = new FakeTransport().failWith(cause).failWith(cause);

        EmailException thrown = assertThrows(EmailException.class, () -> transport.send("Example Mail",
                TransportRequest.get(ENDPOINT, Map.of(), 1, 1)));
        assertThat(thrown.getMessage(), is("Could not reach Example Mail at api.example.com: Connection refused"));
        assertThat(thrown.getCause(), is(sameInstance(cause)));

        thrown = assertThrows(EmailException.class, () -> transport.send("Example Mail",
                TransportRequest.get(URI.create("http://localhost:8080/x"), Map.of(), 1, 1)));
        assertThat(thrown.getMessage(), is("Could not reach Example Mail at localhost:8080: Connection refused"));
        assertThat("no request is repeated", transport.requestCount(), is(2));
    }

    private static TransportResponse response(String body) {
        return new TransportResponse(200, Map.of(), body.getBytes(StandardCharsets.UTF_8));
    }
}
