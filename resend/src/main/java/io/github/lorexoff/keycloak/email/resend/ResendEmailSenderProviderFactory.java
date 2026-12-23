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

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

import java.util.List;

/** Registers the Resend email sender under the id {@code resend}. */
public class ResendEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<ResendConfig> {

    public static final String PROVIDER_ID = "resend";

    public ResendEmailSenderProviderFactory() {
        super(PROVIDER_ID, ResendConfig.SERVICE_NAME);
    }

    @Override
    protected ResendConfig configure(SenderOptions options) {
        return ResendConfig.from(options);
    }

    @Override
    protected EmailSenderProvider createSender(ResendConfig config, HttpTransport transport) {
        return new ResendEmailSenderProvider(config, transport);
    }

    /** Every request carries an {@code Idempotency-Key}, which a repeated request carries again. */
    @Override
    protected String duplicateReason() {
        return null;
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.secret("api-key", "Resend API key, preferably with Sending access limited to the"
                        + " sending domain. Defaults to the RESEND_API_KEY environment variable."),
                OptionMetadata.endpoint("Overrides the Resend API URL, which defaults to https://api.resend.com."),
                OptionMetadata.connectTimeout(ResendConfig.SERVICE_NAME),
                OptionMetadata.readTimeout(ResendConfig.SERVICE_NAME));
    }
}
