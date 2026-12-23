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

import java.util.List;
import java.util.UUID;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the Mailgun email sender under the id {@code mailgun}. */
public class MailgunEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<MailgunConfig> {

    public static final String PROVIDER_ID = "mailgun";

    public MailgunEmailSenderProviderFactory() {
        super(PROVIDER_ID, MailgunConfig.SERVICE_NAME);
    }

    @Override
    protected MailgunConfig configure(SenderOptions options) {
        return MailgunConfig.from(options);
    }

    @Override
    protected EmailSenderProvider createSender(MailgunConfig config, HttpTransport transport) {
        return new MailgunEmailSenderProvider(config, transport, () -> "keycloak-" + UUID.randomUUID());
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.secret("api-key", "Mailgun API key; use a domain sending key of the sending domain."
                        + " Defaults to the MAILGUN_API_KEY environment variable."),
                OptionMetadata.string("domain", "Mailgun sending domain, for example mg.example.com. Defaults to the"
                        + " MAILGUN_DOMAIN environment variable."),
                OptionMetadata.string("region", "Region of the sending domain: us (default), eu or au."),
                OptionMetadata.endpoint("Overrides the Mailgun API base URL, which follows from the region."),
                OptionMetadata.connectTimeout(MailgunConfig.SERVICE_NAME),
                OptionMetadata.readTimeout(MailgunConfig.SERVICE_NAME));
    }
}
