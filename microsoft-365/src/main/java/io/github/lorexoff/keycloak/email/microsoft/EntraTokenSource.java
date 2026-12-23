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

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.AccessTokenSource;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;

/**
 * Obtains a Microsoft Graph token for the application itself, with the
 * <a href="https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow">client
 * credentials grant</a>.
 */
record EntraTokenSource(URI tokenEndpoint, String clientId, String scope, ClientCredential credential)
        implements AccessTokenSource {

    @Override
    public AccessToken fetch(HttpTransport transport, Timeouts timeouts) throws EmailException {
        Map<String, String> form = new HashMap<>(credential.formFields());
        form.put("grant_type", "client_credentials");
        form.put("client_id", clientId);
        form.put("scope", scope);
        return AccessToken.request("Microsoft Entra ID", transport, tokenEndpoint, form, timeouts);
    }
}
