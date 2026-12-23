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

import org.keycloak.provider.ProviderConfigProperty;

/** The descriptions of a sender's options that Keycloak shows an administrator. */
public final class OptionMetadata {

    private OptionMetadata() {
    }

    public static ProviderConfigProperty string(String key, String helpText) {
        return property(key, "string", null, helpText);
    }

    public static ProviderConfigProperty secret(String key, String helpText) {
        ProviderConfigProperty property = string(key, helpText);
        property.setSecret(true);
        return property;
    }

    public static ProviderConfigProperty endpoint(String helpText) {
        return string(SenderOptions.ENDPOINT, helpText);
    }

    public static ProviderConfigProperty connectTimeout(String serviceName) {
        return property(SenderOptions.CONNECT_TIMEOUT, "int", SenderOptions.DEFAULT_TIMEOUT_MILLIS,
                "Milliseconds to wait for the TCP connection to " + serviceName + ". The realm's own connection"
                        + " timeout, when set, takes precedence.");
    }

    public static ProviderConfigProperty readTimeout(String serviceName) {
        return property(SenderOptions.READ_TIMEOUT, "int", SenderOptions.DEFAULT_TIMEOUT_MILLIS,
                "Milliseconds to wait for the " + serviceName + " response. Kept short on purpose: the send happens"
                        + " inside a Keycloak transaction. The realm's own timeout, when set, takes precedence.");
    }

    private static ProviderConfigProperty property(String key, String type, Object defaultValue, String helpText) {
        ProviderConfigProperty property = new ProviderConfigProperty();
        property.setName(key);
        property.setType(type);
        property.setDefaultValue(defaultValue);
        property.setHelpText(helpText);
        return property;
    }
}
