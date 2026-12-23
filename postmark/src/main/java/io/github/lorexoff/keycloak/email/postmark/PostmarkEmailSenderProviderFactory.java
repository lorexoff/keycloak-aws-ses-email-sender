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

package io.github.lorexoff.keycloak.email.postmark;

import java.util.List;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the Postmark email sender under the id {@code postmark}. */
public class PostmarkEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<PostmarkConfig> {

    public static final String PROVIDER_ID = "postmark";

    public PostmarkEmailSenderProviderFactory() {
        super(PROVIDER_ID, PostmarkConfig.SERVICE_NAME);
    }

    @Override
    protected PostmarkConfig configure(SenderOptions options) {
        return PostmarkConfig.from(options);
    }

    @Override
    protected EmailSenderProvider createSender(PostmarkConfig config, HttpTransport transport) {
        return new PostmarkEmailSenderProvider(config, transport);
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.secret("server-token", "Server API token of the Postmark server that sends."
                        + " Defaults to the POSTMARK_SERVER_TOKEN environment variable."),
                OptionMetadata.string("message-stream", "Id of the transactional message stream to send through."
                        + " Defaults to " + PostmarkConfig.DEFAULT_MESSAGE_STREAM + "."),
                OptionMetadata.endpoint("Overrides the Postmark API URL, which defaults to "
                        + PostmarkConfig.DEFAULT_URL + "."),
                OptionMetadata.connectTimeout(PostmarkConfig.SERVICE_NAME),
                OptionMetadata.readTimeout(PostmarkConfig.SERVICE_NAME));
    }
}
