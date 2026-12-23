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

import org.keycloak.email.EmailException;

/**
 * Executes an {@link TransportRequest} exactly as described.
 * <p>
 * "Exactly" is the whole contract. An implementation must not add, remove, reorder or rewrite any
 * header the caller set, must not follow redirects, and must not itself retry a request whose bytes
 * already reached the wire: the first two would break a signed request or replay its credentials
 * elsewhere, the third would send a transactional email twice to a service without an idempotency key.
 * <p>
 * The last one is only as strong as the client underneath. {@code KeycloakHttpTransport} runs on the
 * server's shared Apache client, which installs a retry handler of its own and turns it into a
 * resend-after-send when {@code spi-connections-http-client--default--max-retries} is set; that cannot
 * be opted out of per request, so a sender's factory warns at startup when it sees it.
 */
public interface HttpTransport {

    TransportResponse exchange(TransportRequest request) throws IOException;

    /**
     * {@link #exchange} for a service's API, with a failure an administrator can act on.
     * <p>
     * Deliberately not retried: a request that failed after reaching the service cannot be distinguished
     * from one that never arrived, and resending it could deliver the same email twice. Keycloak's SMTP
     * sender does not retry either.
     *
     * @param serviceName the service's display name, for the error message
     * @return the response, whatever its status
     */
    default TransportResponse send(String serviceName, TransportRequest request) throws EmailException {
        try {
            return exchange(request);
        } catch (IOException e) {
            URI uri = request.uri();
            throw new EmailException("Could not reach " + serviceName + " at " + uri.getHost()
                    + (uri.getPort() == -1 ? "" : ":" + uri.getPort()) + ": " + e.getMessage(), e);
        }
    }
}
