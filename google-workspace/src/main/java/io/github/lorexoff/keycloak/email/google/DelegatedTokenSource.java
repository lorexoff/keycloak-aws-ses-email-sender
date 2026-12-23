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

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.AccessTokenSource;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;

/**
 * Domain-wide delegation: exchanges an assertion that names a Workspace user, signed as the service account, for
 * an access token that can only send mail as that user.
 */
final class DelegatedTokenSource implements AccessTokenSource {

    /**
     * Fixed, and not an option: whoever receives the assertion can send as the user it names. It is also the only
     * audience Google accepts.
     */
    static final URI TOKEN_ENDPOINT = URI.create("https://oauth2.googleapis.com/token");

    static final String SCOPE = "https://www.googleapis.com/auth/gmail.send";

    /** The longest Google accepts. */
    private static final Duration ASSERTION_LIFETIME = Duration.ofHours(1);

    private static final String DELEGATION_ADVICE = "authorise the service account's numeric client ID for the scope "
            + SCOPE + " under domain-wide delegation in the Workspace Admin console; a change can take up to 24 hours";

    private static final Map<String, String> ADVICE = Map.of(
            "unauthorized_client", DELEGATION_ADVICE,
            "access_denied", DELEGATION_ADVICE,
            "invalid_grant", "the sender must be an existing user of the Workspace domain, the server's clock must be"
                    + " right, and the service account's key must be active");

    private final String user;
    private final AssertionSigner signer;
    private final Clock clock;

    DelegatedTokenSource(String user, AssertionSigner signer, Clock clock) {
        this.user = user;
        this.signer = signer;
        this.clock = clock;
    }

    @Override
    public AccessToken fetch(HttpTransport transport, Timeouts timeouts) throws EmailException {
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", user);
        claims.put("scope", SCOPE);
        claims.put("aud", TOKEN_ENDPOINT.toString());
        claims.put("iat", now);
        claims.put("exp", now + ASSERTION_LIFETIME.toSeconds());

        return TokenEndpoint.request("Google", transport, TOKEN_ENDPOINT, Map.of(
                "grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer",
                "assertion", signer.sign(claims, transport, timeouts)), timeouts, ADVICE);
    }

    @Override
    public int maxRequests() {
        return signer.maxRequests() + 1;
    }
}
