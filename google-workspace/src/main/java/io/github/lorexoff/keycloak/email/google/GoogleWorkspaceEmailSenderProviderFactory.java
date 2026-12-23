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

package io.github.lorexoff.keycloak.email.google;

import java.time.Clock;
import java.util.List;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.DirectHttpTransport;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the Google Workspace email sender under the id {@code google-workspace}. */
public class GoogleWorkspaceEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<GoogleWorkspaceConfig> {

    public static final String PROVIDER_ID = "google-workspace";

    public GoogleWorkspaceEmailSenderProviderFactory() {
        super(PROVIDER_ID, GoogleWorkspaceConfig.SERVICE_NAME);
    }

    @Override
    protected GoogleWorkspaceConfig configure(SenderOptions options) {
        return GoogleWorkspaceConfig.from(options, new DirectHttpTransport(), Clock.systemUTC());
    }

    @Override
    protected EmailSenderProvider createSender(GoogleWorkspaceConfig config, HttpTransport transport) {
        return new GoogleWorkspaceEmailSenderProvider(config, transport);
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.string(GoogleWorkspaceConfig.AUTHENTICATION, "How the server authenticates to Google:"
                        + " metadata (the default) for the metadata server of GKE or Compute Engine,"
                        + " workload-identity-federation for a projected token on another platform, or key-file for a"
                        + " service account key. The first two store no secret."),
                OptionMetadata.string(GoogleWorkspaceConfig.SERVICE_ACCOUNT, "Email address of the service account that"
                        + " has domain-wide delegation. Required, except with key-file, where the file names it."),
                OptionMetadata.string(GoogleWorkspaceConfig.SENDER, "Address of the Workspace user that every realm"
                        + " sends as. Required. A realm's From must be this address or one of its verified aliases."),
                OptionMetadata.string(GoogleWorkspaceConfig.FEDERATED_TOKEN_FILE, "Path of the platform's identity"
                        + " token. Required with workload-identity-federation."),
                OptionMetadata.string(GoogleWorkspaceConfig.FEDERATION_AUDIENCE, "Full resource name of the workload"
                        + " identity pool provider, //iam.googleapis.com/projects/<project number>/locations/global/"
                        + "workloadIdentityPools/<pool>/providers/<provider>."
                        + " Required with workload-identity-federation."),
                OptionMetadata.string(GoogleWorkspaceConfig.KEY_FILE, "Path of the service account's JSON key. Required"
                        + " with key-file. Defaults to the GOOGLE_APPLICATION_CREDENTIALS environment variable."),
                OptionMetadata.endpoint("Overrides the Gmail API URL, which defaults to "
                        + GoogleWorkspaceConfig.DEFAULT_ENDPOINT + ". It does not change where tokens are requested."),
                OptionMetadata.connectTimeout("Google"),
                OptionMetadata.readTimeout("Google"));
    }
}
