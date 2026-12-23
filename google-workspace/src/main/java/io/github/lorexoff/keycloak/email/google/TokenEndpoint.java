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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;

/** {@link AccessToken#request} with what an administrator can do about a refusal. */
final class TokenEndpoint {

    private TokenEndpoint() {
    }

    /** @param advice what to check, by OAuth 2.0 error code */
    static AccessToken request(String serverName, HttpTransport transport, URI uri, Map<String, String> form,
                               Timeouts timeouts, Map<String, String> advice) throws EmailException {
        AtomicReference<TransportResponse> answer = new AtomicReference<>();
        try {
            return AccessToken.request(serverName, request -> {
                answer.set(transport.exchange(request));
                return answer.get();
            }, uri, form, timeouts);
        } catch (EmailException e) {
            TransportResponse response = answer.get();
            if (response == null) {
                throw e;
            }
            String remedy = advice.get(response.json().path("error").asText(""));
            throw new EmailException(e.getMessage() + (remedy == null ? "" : " [" + remedy + "]")
                    + GoogleApiError.temporary(response.status()), e);
        }
    }
}
