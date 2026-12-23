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

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.AccessTokenSource;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.ProjectedTokenFile;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;

/** The Google Cloud access token of the identity that Keycloak runs as, from the platform and without a secret. */
final class CallerTokens {

    static final URI METADATA_TOKEN = URI.create(
            "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token");
    static final URI STS_TOKEN = URI.create("https://sts.googleapis.com/v1/token");

    private static final String METADATA_SERVER = "Google metadata server";

    private CallerTokens() {
    }

    /**
     * GKE or Compute Engine.
     *
     * @param direct a transport without a proxy: the server is on the machine itself
     */
    static AccessTokenSource metadata(HttpTransport direct) {
        return (transport, timeouts) -> {
            TransportResponse response;
            try {
                response = direct.send(METADATA_SERVER, TransportRequest.get(METADATA_TOKEN,
                        Map.of("Metadata-Flavor", "Google"), timeouts.connectMillis(), timeouts.readMillis()));
            } catch (EmailException e) {
                throw new EmailException(e.getMessage() + " [it exists only on Google Cloud; elsewhere, set the "
                        + GoogleWorkspaceConfig.AUTHENTICATION + " option to " + GoogleWorkspaceConfig.FEDERATION + "]", e);
            }
            return AccessToken.parse(METADATA_SERVER, response);
        };
    }

    /**
     * Any other platform that Google Cloud trusts through a workload identity pool.
     *
     * @param tokenFile the platform's token, read again at each use because the platform replaces it
     * @param audience  the full resource name of the pool's provider
     */
    static AccessTokenSource federation(String tokenFile, String audience) {
        return (transport, timeouts) -> TokenEndpoint.request("Google Security Token Service", transport, STS_TOKEN,
                Map.of("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange",
                        "audience", audience,
                        "scope", "https://www.googleapis.com/auth/cloud-platform",
                        "requested_token_type", "urn:ietf:params:oauth:token-type:access_token",
                        "subject_token_type", "urn:ietf:params:oauth:token-type:jwt",
                        "subject_token", ProjectedTokenFile.read(GoogleWorkspaceConfig.FEDERATED_TOKEN_FILE, tokenFile)
                                .value()), timeouts, Map.of());
    }
}
