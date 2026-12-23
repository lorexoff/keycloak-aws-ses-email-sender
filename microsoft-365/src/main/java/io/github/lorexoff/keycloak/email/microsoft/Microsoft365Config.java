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

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.regex.Pattern;

import io.github.lorexoff.keycloak.email.core.AccessTokenCache;
import io.github.lorexoff.keycloak.email.core.EmailAddresses;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;

/**
 * Server-wide configuration of the Microsoft 365 sender, with the environment variables of the Azure SDKs as
 * fallbacks: the workload identity webhook of a Kubernetes cluster sets them.
 *
 * @param endpoint    the root of Microsoft Graph, without the version
 * @param description the cloud and the way to authenticate, for the startup log
 * @param sendMailUri the operation that sends from the configured mailbox
 * @param tokens      the application's access token, kept between sends
 */
record Microsoft365Config(URI endpoint, String description, URI sendMailUri, AccessTokenCache tokens, Timeouts timeouts)
        implements SenderConfig {

    static final String PROVIDER_ID = "microsoft-365";

    static final String SERVICE_NAME = "Microsoft 365";

    private static final Pattern LOOPBACK = Pattern.compile("localhost|127(\\.[0-9]{1,3}){3}|\\[::1]");

    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** Two labels at least, which also leaves out {@code common} and its like: they name no tenant. */
    private static final Pattern DOMAIN = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+");

    static Microsoft365Config from(SenderOptions options, Clock clock) {
        // Neither message quotes the value: next to these two settings is the one that holds the secret, and
        // pasting it into the wrong one must not print it.
        String tenantId = options.required("tenant-id", "AZURE_TENANT_ID");
        if (!GUID.matcher(tenantId).matches() && !DOMAIN.matcher(tenantId).matches()) {
            throw new SenderConfigurationException("The tenant-id of the Microsoft 365 email sender must be the"
                    + " directory (tenant) ID, a GUID, or a domain of the tenant such as contoso.onmicrosoft.com");
        }
        String clientId = options.required("client-id", "AZURE_CLIENT_ID");
        if (!GUID.matcher(clientId).matches()) {
            throw new SenderConfigurationException("The client-id of the Microsoft 365 email sender must be the"
                    + " application (client) ID of the app registration, a GUID");
        }
        MicrosoftCloud cloud = MicrosoftCloud.of(
                options.oneOf("cloud", MicrosoftCloud.ids(), MicrosoftCloud.GLOBAL.id()));
        URI endpoint = options.url(SenderOptions.ENDPOINT, cloud.graphRoot());
        URI authority = authority(options, cloud);
        ClientCredential credential = ClientCredential.from(options);

        // The scope names the API, whatever host it is reached at, so an overridden endpoint does not change it.
        EntraTokenSource tokenSource = new EntraTokenSource(
                URI.create(authority + "/" + tenantId + "/oauth2/v2.0/token"), clientId,
                cloud.graphRoot() + "/.default", credential);
        return new Microsoft365Config(endpoint, "cloud " + cloud.id() + " with " + credential.description(),
                sendMailUri(options, endpoint), new AccessTokenCache(tokenSource, clock), options.timeouts());
    }

    private static URI authority(SenderOptions options, MicrosoftCloud cloud) {
        // A cluster's webhook injects the authority of the cloud that the cluster is in, which says nothing about
        // where the mailbox is: an explicitly chosen cloud wins over it.
        String[] variables = options.optional("cloud") == null ? new String[]{"AZURE_AUTHORITY_HOST"} : new String[0];
        URI authority = options.url("authority-host", cloud.authorityHost(), variables);
        if (!"https".equalsIgnoreCase(authority.getScheme()) && !LOOPBACK.matcher(authority.getHost()).matches()) {
            throw new SenderConfigurationException("The Microsoft 365 authority-host must be HTTPS, because the"
                    + " application's credential is sent to it, but is '" + authority + "'. Only a loopback address"
                    + " may use HTTP");
        }
        return authority;
    }

    /**
     * Where the messages of every realm go. The mailbox is required, and never the realm's From address: an application
     * can be allowed to send from any mailbox of the organization, and a realm administrator must not choose which.
     */
    private static URI sendMailUri(SenderOptions options, URI endpoint) {
        String sender = options.required("sender");
        try {
            EmailAddresses.requireSendable(SERVICE_NAME, sender, "sender");
        } catch (EmailException e) {
            throw new SenderConfigurationException("spi-email-sender--" + PROVIDER_ID + "--sender cannot be used: "
                    + e.getMessage(), e);
        }
        // URLEncoder writes forms, where a space is a plus sign. In a path it is not.
        String mailbox = URLEncoder.encode(sender, StandardCharsets.UTF_8).replace("+", "%20");
        return URI.create(endpoint + "/v1.0/users/" + mailbox + "/sendMail");
    }
}
