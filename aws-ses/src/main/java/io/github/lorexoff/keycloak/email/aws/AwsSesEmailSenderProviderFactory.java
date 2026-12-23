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

import java.time.Clock;
import java.util.List;

import io.github.lorexoff.keycloak.email.aws.credentials.AwsCredentialsProviderChain;
import io.github.lorexoff.keycloak.email.aws.credentials.AwsEnvironment;
import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProviderFactory;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.OptionMetadata;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.email.EmailSenderProvider;
import org.keycloak.provider.ProviderConfigProperty;

/** Registers the Amazon SES email sender under the id {@code aws-ses}. */
public class AwsSesEmailSenderProviderFactory extends ApiEmailSenderProviderFactory<AwsSesConfig> {

    public static final String PROVIDER_ID = "aws-ses";

    private final Clock clock;

    /** Kept between sends: it holds the resolved AWS credentials. */
    private SesClient client;

    public AwsSesEmailSenderProviderFactory() {
        this(Clock.systemUTC());
    }

    AwsSesEmailSenderProviderFactory(Clock clock) {
        super(PROVIDER_ID, AwsSesConfig.SERVICE_NAME);
        this.clock = clock;
    }

    @Override
    protected AwsSesConfig configure(SenderOptions options) {
        AwsSesConfig config = AwsSesConfig.from(options);
        client = new SesClient(config, AwsCredentialsProviderChain.defaultChain(AwsEnvironment.SYSTEM));
        return config;
    }

    @Override
    protected EmailSenderProvider createSender(AwsSesConfig config, HttpTransport transport) {
        return new AwsSesEmailSenderProvider(config, client, transport, clock);
    }

    @Override
    protected String duplicateReason() {
        return "the SES API has no idempotency token";
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return List.of(
                OptionMetadata.string("region", "AWS region hosting the verified SES identity, for example"
                        + " eu-central-1."
                        + " Defaults to the AWS_REGION or AWS_DEFAULT_REGION environment variable."
                        + " SES identities are per region: a domain verified in one region does not exist in another."),
                OptionMetadata.endpoint("Overrides the SES endpoint URL, which defaults to"
                        + " https://email.<region>.amazonaws.com."
                        + " Set it for a VPC endpoint, a FIPS endpoint, or a local stub in tests."
                        + " Defaults to the AWS_ENDPOINT_URL_SESV2 or AWS_ENDPOINT_URL environment variable."),
                OptionMetadata.string("configuration-set", "Name of the SES configuration set to send through, which is"
                        + " how open, bounce and complaint events are published to CloudWatch, SNS or EventBridge."
                        + " Optional."),
                OptionMetadata.connectTimeout("SES"),
                OptionMetadata.readTimeout("SES"));
    }
}
