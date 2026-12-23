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

import java.util.Map;

import io.github.lorexoff.keycloak.email.core.ProjectedTokenFile;
import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailException;

/** How the application proves its identity to Microsoft Entra ID. */
interface ClientCredential {

    String TOKEN_FILE = "federated-token-file";
    String TOKEN_FILE_VARIABLE = "AZURE_FEDERATED_TOKEN_FILE";
    String SECRET = "client-secret";
    String SECRET_VARIABLE = "AZURE_CLIENT_SECRET";

    /** The fields it adds to the token request. */
    Map<String, String> formFields() throws EmailException;

    /** For the startup log. */
    String description();

    /**
     * Chooses the one that is configured. An option wins over the environment, because a platform can inject its
     * variables into every pod. Within the environment, federation wins over the secret it makes unnecessary.
     */
    static ClientCredential from(SenderOptions options) {
        String tokenFile = options.optional(TOKEN_FILE);
        Secret secret = options.optionalSecret(SECRET);
        if (tokenFile != null && secret != null) {
            throw new SenderConfigurationException("Both --" + optionName(TOKEN_FILE) + " and --" + optionName(SECRET)
                    + " are set. The Microsoft 365 email sender authenticates in one way: remove one of them");
        }
        if (tokenFile != null) {
            return new FederatedToken(optionName(TOKEN_FILE), tokenFile);
        }
        if (secret != null) {
            return new ClientSecret(secret);
        }
        tokenFile = options.optional(TOKEN_FILE, TOKEN_FILE_VARIABLE);
        if (tokenFile != null) {
            return new FederatedToken(TOKEN_FILE_VARIABLE, tokenFile);
        }
        secret = options.optionalSecret(SECRET, SECRET_VARIABLE);
        if (secret != null) {
            return new ClientSecret(secret);
        }
        throw new SenderConfigurationException("No credential configured for the Microsoft 365 email sender. Set --"
                + optionName(TOKEN_FILE) + " or " + TOKEN_FILE_VARIABLE + " for workload identity federation, or --"
                + optionName(SECRET) + " or " + SECRET_VARIABLE + " for a client secret");
    }

    private static String optionName(String key) {
        return "spi-email-sender--" + Microsoft365Config.PROVIDER_ID + "--" + key;
    }

    /** A token that the platform issues to the workload, which Microsoft Entra ID trusts: nothing secret is stored. */
    record FederatedToken(String setting, String path) implements ClientCredential {

        @Override
        public Map<String, String> formFields() throws EmailException {
            return Map.of(
                    "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer",
                    "client_assertion", ProjectedTokenFile.read(setting, path).value());
        }

        @Override
        public String description() {
            return "workload identity federation";
        }
    }

    record ClientSecret(Secret secret) implements ClientCredential {

        @Override
        public Map<String, String> formFields() {
            return Map.of("client_secret", secret.value());
        }

        @Override
        public String description() {
            return "a client secret";
        }
    }
}
