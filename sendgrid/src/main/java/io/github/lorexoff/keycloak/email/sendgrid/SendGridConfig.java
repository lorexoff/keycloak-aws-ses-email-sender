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
package io.github.lorexoff.keycloak.email.sendgrid;

import java.net.URI;
import java.util.List;

import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

/**
 * Server-wide configuration of the SendGrid sender.
 *
 * @param apiKey   the API key, which prints as nothing
 * @param region   {@code global} or {@code eu}
 * @param endpoint the full Mail Send URL
 */
record SendGridConfig(Secret apiKey, String region, URI endpoint, Timeouts timeouts) implements SenderConfig {

    static final String SERVICE_NAME = "SendGrid";

    static final String SEND_PATH = "/v3/mail/send";

    static SendGridConfig from(SenderOptions options) {
        Secret apiKey = options.requiredSecret("api-key", "SENDGRID_API_KEY");
        String region = options.oneOf("region", List.of("global", "eu"), "global");
        // An EU subuser's key only works on the EU host.
        URI base = options.url(SenderOptions.ENDPOINT,
                region.equals("eu") ? "https://api.eu.sendgrid.com" : "https://api.sendgrid.com");
        return new SendGridConfig(apiKey, region, URI.create(base + SEND_PATH), options.timeouts());
    }

    @Override
    public String description() {
        return "region " + region;
    }
}
