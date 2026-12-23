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

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import io.github.lorexoff.keycloak.email.core.AccessTokenCache;
import io.github.lorexoff.keycloak.email.core.EmailAddresses;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;

/**
 * The server options of the Google Workspace sender, and what it keeps between sends.
 *
 * @param endpoint            the Gmail API's send operation
 * @param authentication      how the server proves who it is to Google
 * @param accessToken         the Gmail access token of the one Workspace user that every realm sends as
 * @param timeouts            the server-wide timeouts
 * @param envelopeFromWarning whether the warning about the realm's envelope-from was already logged
 */
record GoogleWorkspaceConfig(URI endpoint, String authentication, AccessTokenCache accessToken, Timeouts timeouts,
                             AtomicBoolean envelopeFromWarning) implements SenderConfig {

    /** What the shared code calls this service in the errors an administrator reads. */
    static final String SERVICE_NAME = "Google Workspace";

    static final String AUTHENTICATION = "authentication";
    static final String METADATA = "metadata";
    static final String FEDERATION = "workload-identity-federation";
    static final String KEY_FILE_MODE = "key-file";

    static final String SENDER = "sender";
    static final String SERVICE_ACCOUNT = "service-account";
    static final String FEDERATED_TOKEN_FILE = "federated-token-file";
    static final String FEDERATION_AUDIENCE = "federation-audience";
    static final String KEY_FILE = "key-file";
    static final String KEY_FILE_VARIABLE = "GOOGLE_APPLICATION_CREDENTIALS";

    static final String DEFAULT_ENDPOINT = "https://gmail.googleapis.com";

    /** {@code me} is the user the access token was issued for. */
    private static final String SEND_PATH = "/gmail/v1/users/me/messages/send";

    /** Strict because the address becomes part of the URL of a request that carries a Google Cloud token. */
    private static final Pattern SERVICE_ACCOUNT_EMAIL =
            Pattern.compile("[A-Za-z0-9-]+@([a-z0-9-]+\\.)+gserviceaccount\\.com");

    private static final Pattern PROVIDER_RESOURCE = Pattern.compile("//iam\\.googleapis\\.com/projects/[0-9]+"
            + "/locations/[a-z0-9-]+/workloadIdentityPools/[a-z0-9-]+/providers/[a-z0-9-]+");

    /** @param metadataTransport reaches the metadata server without a proxy */
    static GoogleWorkspaceConfig from(SenderOptions options, HttpTransport metadataTransport, Clock clock) {
        String authentication = options.oneOf(AUTHENTICATION, List.of(METADATA, FEDERATION, KEY_FILE_MODE), METADATA);
        AssertionSigner signer = switch (authentication) {
            case FEDERATION -> new IamCredentialsSigner(serviceAccount(options), CallerTokens.federation(
                    options.required(FEDERATED_TOKEN_FILE), federationAudience(options)));
            case KEY_FILE_MODE -> new KeyFileSigner(options.required(KEY_FILE, KEY_FILE_VARIABLE));
            default -> new IamCredentialsSigner(serviceAccount(options), CallerTokens.metadata(metadataTransport));
        };
        return new GoogleWorkspaceConfig(
                URI.create(options.url(SenderOptions.ENDPOINT, DEFAULT_ENDPOINT) + SEND_PATH), authentication,
                new AccessTokenCache(new DelegatedTokenSource(sender(options), signer, clock), clock),
                options.timeouts(), new AtomicBoolean());
    }

    @Override
    public String description() {
        return "authentication " + authentication;
    }

    private static String serviceAccount(SenderOptions options) {
        String email = options.required(SERVICE_ACCOUNT);
        if (!SERVICE_ACCOUNT_EMAIL.matcher(email).matches()) {
            throw new SenderConfigurationException("The " + SERVICE_ACCOUNT + " option must be the email address of a"
                    + " service account, such as keycloak@my-project.iam.gserviceaccount.com, but is '" + email + "'");
        }
        return email;
    }

    private static String federationAudience(SenderOptions options) {
        String audience = options.required(FEDERATION_AUDIENCE);
        if (!PROVIDER_RESOURCE.matcher(audience).matches()) {
            throw new SenderConfigurationException("The " + FEDERATION_AUDIENCE + " option must be the full resource"
                    + " name of a workload identity pool provider, //iam.googleapis.com/projects/<project number>"
                    + "/locations/global/workloadIdentityPools/<pool>/providers/<provider>, but is '" + audience + "'");
        }
        return audience;
    }

    /**
     * Required, and never taken from a realm: delegation covers every user of the domain, so a default of the realm's
     * From address would let whoever administers a realm choose the user that the server acts as.
     */
    private static String sender(SenderOptions options) {
        String sender = options.required(SENDER);
        try {
            return EmailAddresses.requireSendable(SERVICE_NAME, sender, SENDER);
        } catch (EmailException e) {
            throw new SenderConfigurationException("The " + SENDER + " option cannot be used: " + e.getMessage(), e);
        }
    }
}
