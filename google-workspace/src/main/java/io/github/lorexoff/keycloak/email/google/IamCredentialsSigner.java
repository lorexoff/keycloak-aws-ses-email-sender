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

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.AccessTokenSource;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

/**
 * Has Google sign with the key it manages for the service account ({@code signJwt} of the IAM Credentials API),
 * so that no key exists outside Google.
 */
final class IamCredentialsSigner implements AssertionSigner {

    private static final String SERVER_NAME = "Google IAM Credentials API";

    private final String serviceAccount;
    private final AccessTokenSource caller;
    private final URI signJwt;

    /**
     * @param serviceAccount a validated service account address
     * @param caller         the token of the identity that Keycloak runs as
     */
    IamCredentialsSigner(String serviceAccount, AccessTokenSource caller) {
        this.serviceAccount = serviceAccount;
        this.caller = caller;
        // The "-" stands for the project, which this API does not accept.
        this.signJwt = URI.create("https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/"
                + serviceAccount + ":signJwt");
    }

    @Override
    public String sign(Map<String, Object> claims, HttpTransport transport, Timeouts timeouts) throws EmailException {
        Map<String, Object> payload = new LinkedHashMap<>(claims);
        payload.put("iss", serviceAccount);
        TransportRequest request;
        try {
            request = TransportRequest.postJson(signJwt,
                    Map.of("Authorization", caller.fetch(transport, timeouts).bearer()),
                    Map.of("payload", JsonSerialization.writeValueAsString(payload)), timeouts);
        } catch (IOException e) {
            throw new EmailException("Failed to serialise the claims to sign", e);
        }
        TransportResponse response = transport.send(SERVER_NAME, request);
        if (!response.isSuccessful()) {
            throw new EmailException(GoogleApiError.parse(response).describe(SERVER_NAME + " refused to sign")
                    + (response.status() == 403 ? " [the identity Keycloak runs as needs"
                            + " roles/iam.serviceAccountTokenCreator on the service account, and the API must be enabled"
                            + " in its project]" : ""));
        }
        String jwt = response.json().path("signedJwt").asText("");
        if (jwt.isBlank()) {
            throw new EmailException(SERVER_NAME + " returned no signed JWT");
        }
        return jwt;
    }

    @Override
    public int maxRequests() {
        return caller.maxRequests() + 1;
    }
}
