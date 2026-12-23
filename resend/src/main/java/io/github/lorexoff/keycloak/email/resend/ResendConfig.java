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

package io.github.lorexoff.keycloak.email.resend;

import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import java.net.URI;

/** The server options of the Resend sender. */
record ResendConfig(Secret apiKey, URI endpoint, Timeouts timeouts) implements SenderConfig {

    static final String SERVICE_NAME = "Resend";

    static ResendConfig from(SenderOptions options) {
        return new ResendConfig(options.requiredSecret("api-key", "RESEND_API_KEY"),
                options.url(SenderOptions.ENDPOINT, "https://api.resend.com"), options.timeouts());
    }
}
