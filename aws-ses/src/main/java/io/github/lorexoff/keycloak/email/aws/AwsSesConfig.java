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

package io.github.lorexoff.keycloak.email.aws;

import java.net.URI;

import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

/**
 * Server-wide configuration of the SES sender, resolved once at boot.
 * <p>
 * Everything here is an SPI option ({@code --spi-email-sender--aws-ses--<key>}) with an AWS-standard
 * environment variable as a fallback, so a server already configured the way every other AWS tool on
 * the box is configured needs no Keycloak-specific settings at all.
 * <p>
 * What is deliberately <em>not</em> here is credentials. There is no {@code access-key} option: a
 * long-lived AWS key does not belong in Keycloak's configuration, and the standard AWS chain already
 * covers every way to supply one — an IAM role where one exists,
 * {@code AWS_ACCESS_KEY_ID}/{@code AWS_SECRET_ACCESS_KEY} in the process environment where it does not.
 * <p>
 * Per-realm settings are not here either. The email sender is resolved once for the whole server, so
 * a per-realm region or endpoint would be a setting Keycloak has no way to honour. The realm keeps
 * what is genuinely per-realm — sender address, display name, reply-to — in its existing SMTP block.
 */
public final class AwsSesConfig implements SenderConfig {

    /** What the shared code calls this service in the errors an administrator reads. */
    static final String SERVICE_NAME = "Amazon SES";

    /**
     * SES answers on {@code email.<region>.amazonaws.com} but signs as {@code ses}. The two are not
     * interchangeable and the hostname is not the source of the signing name.
     */
    static final String SIGNING_SERVICE = "ses";

    static final String SEND_EMAIL_PATH = "/v2/email/outbound-emails";

    private final String region;
    private final URI sendEmailUri;
    private final String hostHeader;
    private final String configurationSetName;
    private final Timeouts timeouts;

    private AwsSesConfig(String region, URI sendEmailUri, String configurationSetName, Timeouts timeouts) {
        this.region = region;
        this.sendEmailUri = sendEmailUri;
        this.hostHeader = hostHeader(sendEmailUri);
        this.configurationSetName = configurationSetName;
        this.timeouts = timeouts;
    }

    static AwsSesConfig from(SenderOptions options) {
        String region = options.optional("region", "AWS_REGION", "AWS_DEFAULT_REGION");
        if (region == null) {
            throw new SenderConfigurationException("No AWS region configured for the Amazon SES email sender."
                    + " Set --spi-email-sender--aws-ses--region, or AWS_REGION in the server environment."
                    + " SES identities are per region: a verified domain in one region does not exist in another.");
        }
        if (!AwsRegion.isValid(region)) {
            throw new SenderConfigurationException("'" + region + "' is not a valid AWS region name");
        }

        String endpoint = options.optional(SenderOptions.ENDPOINT, "AWS_ENDPOINT_URL_SESV2", "AWS_ENDPOINT_URL");
        // The suffix comes from the region's partition: hard-coding amazonaws.com would build an
        // endpoint that does not resolve in the China partition, where cn-north-1 answers on
        // amazonaws.com.cn.
        URI base = endpoint == null
                ? URI.create("https://email." + region + "." + AwsRegion.dnsSuffix(region))
                : SenderOptions.parseUrl(endpoint, "Amazon SES endpoint URL",
                        "https://email.eu-central-1.amazonaws.com");

        String configurationSet = options.optional("configuration-set");
        return new AwsSesConfig(region, URI.create(base + SEND_EMAIL_PATH), configurationSet, options.timeouts());
    }

    /**
     * The {@code Host} header value, computed here rather than left to the HTTP client because it is
     * signed: if the client renders it differently — appending an explicit {@code :443} the signature
     * did not cover, for instance — AWS answers 403 with nothing to explain why.
     */
    private static String hostHeader(URI uri) {
        return uri.getPort() == -1 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
    }

    @Override
    public URI endpoint() {
        return sendEmailUri;
    }

    @Override
    public String description() {
        return "region " + region;
    }

    public String region() {
        return region;
    }

    public URI sendEmailUri() {
        return sendEmailUri;
    }

    public String hostHeader() {
        return hostHeader;
    }

    public String configurationSetName() {
        return configurationSetName;
    }

    Timeouts timeouts() {
        return timeouts;
    }
}
