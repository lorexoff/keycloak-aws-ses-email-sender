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

import org.keycloak.email.EmailException;

/**
 * How a service obtains an access token: with a client secret, an assertion from a projected token file, a
 * certificate, a signing API, or a metadata server.
 */
@FunctionalInterface
public interface AccessTokenSource {

    /**
     * Obtains a new token; {@link AccessTokenCache} decides when.
     *
     * @param transport Keycloak's shared HTTP client. A source that calls a link-local metadata server
     *                  brings its own {@link DirectHttpTransport}.
     * @param timeouts  the timeouts of the send that needs the token, for each request the source makes
     * @throws EmailException with a message that contains no token, assertion or secret
     */
    AccessToken fetch(HttpTransport transport, Timeouts timeouts) throws EmailException;

    /**
     * How many requests one {@link #fetch} can make, one after the other. The sends that wait for it wait that
     * many times longer.
     */
    default int maxRequests() {
        return 1;
    }
}
