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

import java.util.List;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the SendGrid email sender under the id {@code sendgrid}. */
public class SendGridEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<SendGridConfig> {

    public static final String PROVIDER_ID = "sendgrid";

    public SendGridEmailSenderProviderFactory() {
        super(PROVIDER_ID, SendGridConfig.SERVICE_NAME);
    }

    @Override
    protected SendGridConfig configure(SenderOptions options) {
        return SendGridConfig.from(options);
    }

    @Override
    protected EmailSenderProvider createSender(SendGridConfig config, HttpTransport transport) {
        return new SendGridEmailSenderProvider(config, transport);
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.secret("api-key", "SendGrid API key with the Mail Send permission only."
                        + " Defaults to the SENDGRID_API_KEY environment variable."),
                OptionMetadata.string("region", "global (the default) or eu, for the API key of an EU regional"
                        + " subuser."),
                OptionMetadata.endpoint("Overrides the region's API URL, https://api.sendgrid.com or"
                        + " https://api.eu.sendgrid.com. The path /v3/mail/send is appended to it."),
                OptionMetadata.connectTimeout(SendGridConfig.SERVICE_NAME),
                OptionMetadata.readTimeout(SendGridConfig.SERVICE_NAME));
    }
}
