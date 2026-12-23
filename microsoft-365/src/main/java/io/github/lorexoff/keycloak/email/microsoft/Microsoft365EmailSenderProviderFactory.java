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

import java.time.Clock;
import java.util.List;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the Microsoft 365 email sender under the id {@value #PROVIDER_ID}. */
public final class Microsoft365EmailSenderProviderFactory extends ApiEmailSenderProviderFactory<Microsoft365Config> {

    public static final String PROVIDER_ID = Microsoft365Config.PROVIDER_ID;

    public Microsoft365EmailSenderProviderFactory() {
        super(PROVIDER_ID, Microsoft365Config.SERVICE_NAME);
    }

    @Override
    protected Microsoft365Config configure(SenderOptions options) {
        return Microsoft365Config.from(options, Clock.systemUTC());
    }

    @Override
    protected EmailSenderProvider createSender(Microsoft365Config config, HttpTransport transport) {
        return new Microsoft365EmailSenderProvider(config, transport);
    }

    @Override
    protected String duplicateReason() {
        return "Microsoft Graph documents no idempotency key for sendMail";
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.string("tenant-id", "Directory (tenant) ID, or a domain of the tenant."
                        + " Defaults to the AZURE_TENANT_ID environment variable."),
                OptionMetadata.string("client-id", "Application (client) ID of the app registration."
                        + " Defaults to the AZURE_CLIENT_ID environment variable."),
                OptionMetadata.string(ClientCredential.TOKEN_FILE, "File with the token that the platform issues to"
                        + " Keycloak, for workload identity federation. It needs no stored secret."
                        + " Defaults to the AZURE_FEDERATED_TOKEN_FILE environment variable."),
                OptionMetadata.secret(ClientCredential.SECRET, "Client secret of the app registration, when there is no"
                        + " workload identity federation. Set only one of the two."
                        + " Defaults to the AZURE_CLIENT_SECRET environment variable."),
                OptionMetadata.string("sender", "User principal name of the Exchange Online mailbox that sends the"
                        + " email of every realm. Required. The From address of a realm must be one that this mailbox"
                        + " may send as."),
                OptionMetadata.string("cloud", "Microsoft cloud of the tenant: "
                        + String.join(", ", MicrosoftCloud.ids()) + ". Defaults to global."),
                OptionMetadata.endpoint("Overrides the root URL of Microsoft Graph, which depends on the cloud."
                        + " Set it for a proxy, or a local stub in tests."),
                OptionMetadata.string("authority-host", "Overrides the URL of the host that issues the access tokens,"
                        + " which depends on the cloud. It must be HTTPS. When neither this option nor the cloud is set,"
                        + " it defaults to the AZURE_AUTHORITY_HOST environment variable."),
                OptionMetadata.connectTimeout(Microsoft365Config.SERVICE_NAME),
                OptionMetadata.readTimeout(Microsoft365Config.SERVICE_NAME));
    }
}
