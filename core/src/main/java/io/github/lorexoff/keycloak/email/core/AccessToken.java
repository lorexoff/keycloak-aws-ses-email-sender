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
import java.util.Map;
import java.util.Set;

import org.keycloak.email.EmailException;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * An OAuth 2.0 access token, as a token endpoint (RFC 6749) or a cloud's metadata server returns it.
 *
 * @param secret   the token itself
 * @param lifetime how long it is valid from the moment it was requested
 */
public record AccessToken(Secret secret, Duration lifetime) {

    /** The form fields that hold a credential (RFC 6749, 7521 and 8693), so that no error can echo one. */
    private static final Set<String> CREDENTIAL_FIELDS =
            Set.of("client_secret", "client_assertion", "assertion", "subject_token");

    /** A bound on what a server can claim, so that the arithmetic on it cannot overflow. */
    private static final long MAX_LIFETIME_SECONDS = Duration.ofDays(1).toSeconds();

    /** The value of the {@code Authorization} header. */
    public String bearer() {
        return "Bearer " + secret.value();
    }

    /**
     * Requests a token with a form POST.
     *
     * @param serverName the display name of the authorization server, for the error messages
     */
    public static AccessToken request(String serverName, HttpTransport transport, URI tokenEndpoint,
                                      Map<String, String> form, Timeouts timeouts) throws EmailException {
        TransportResponse response = transport.send(serverName,
                TransportRequest.postForm(tokenEndpoint, Map.of("Accept", "application/json"), form, timeouts));
        return parse(serverName, response, form);
    }

    /** Reads the answer to a request that is not a form POST, such as a GET to a metadata server. */
    public static AccessToken parse(String serverName, TransportResponse response) throws EmailException {
        return parse(serverName, response, Map.of());
    }

    private static AccessToken parse(String serverName, TransportResponse response, Map<String, String> form)
            throws EmailException {
        JsonNode body = response.json();
        if (!response.isSuccessful()) {
            throw new EmailException(refusal(serverName, response.status(), body, form));
        }
        // asLong reads a number and a numeric string alike: some metadata servers send the latter.
        long lifetimeSeconds = body.path("expires_in").asLong(0);
        String token = body.path("access_token").asText("");
        if (lifetimeSeconds <= 0 || token.isBlank()) {
            throw new EmailException(serverName + " returned no access token, or one without a valid lifetime");
        }
        try {
            return new AccessToken(new Secret(token),
                    Duration.ofSeconds(Math.min(lifetimeSeconds, MAX_LIFETIME_SECONDS)));
        } catch (IllegalArgumentException e) {
            throw new EmailException(serverName + " returned an access token that " + e.getMessage());
        }
    }

    private static String refusal(String serverName, int status, JsonNode body, Map<String, String> form) {
        StringBuilder message = new StringBuilder(serverName).append(" refused to issue an access token (HTTP ")
                .append(status);
        String error = body.path("error").asText("");
        if (!error.isBlank()) {
            message.append(", ").append(withoutCredentials(error, form));
        }
        message.append(')');
        String description = body.path("error_description").asText("");
        // Some servers append their trace ids and a timestamp to the sentence, and send them as fields too.
        int trace = description.indexOf("Trace ID:");
        String sentence = (trace < 0 ? description : description.substring(0, trace)).strip();
        if (!sentence.isEmpty()) {
            message.append(": ").append(withoutCredentials(sentence, form));
        }
        String traceId = body.path("trace_id").asText("");
        if (!traceId.isBlank()) {
            message.append(" [trace id: ").append(withoutCredentials(traceId, form)).append(']');
        }
        return message.toString();
    }

    private static String withoutCredentials(String text, Map<String, String> form) {
        String clean = text;
        for (String field : CREDENTIAL_FIELDS) {
            String credential = form.get(field);
            if (credential != null && !credential.isEmpty()) {
                clean = clean.replace(credential, "<redacted>");
            }
        }
        return ServiceText.safe(clean);
    }
}
