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
package io.github.lorexoff.keycloak.email.mailgun;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

/**
 * The server options of the Mailgun sender.
 *
 * @param sendUri the {@code messages.mime} operation of the sending domain
 */
record MailgunConfig(Secret apiKey, String domain, String region, URI sendUri, Timeouts timeouts)
        implements SenderConfig {

    static final String SERVICE_NAME = "Mailgun";

    private static final String LABEL = "[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?";

    /** The domain goes into the request path, so nothing but a host name may get there. */
    private static final Pattern HOST_NAME = Pattern.compile(LABEL + "(\\." + LABEL + ")+");

    static MailgunConfig from(SenderOptions options) {
        Secret apiKey = options.requiredSecret("api-key", "MAILGUN_API_KEY");
        String domain = options.required("domain", "MAILGUN_DOMAIN");
        if (domain.length() > 253 || !HOST_NAME.matcher(domain).matches()) {
            throw new SenderConfigurationException("'" + domain + "' is not a valid Mailgun sending domain: set"
                    + " the domain name alone, for example mg.example.com");
        }
        String region = options.oneOf("region", List.of("us", "eu", "au"), "us");
        String host = "us".equals(region) ? "https://api.mailgun.net" : "https://api." + region + ".mailgun.net";
        URI base = options.url(SenderOptions.ENDPOINT, host);
        return new MailgunConfig(apiKey, domain, region, URI.create(base + "/v3/" + domain + "/messages.mime"),
                options.timeouts());
    }

    @Override
    public URI endpoint() {
        return sendUri;
    }

    @Override
    public String description() {
        return "domain " + domain + ", region " + region;
    }
}
