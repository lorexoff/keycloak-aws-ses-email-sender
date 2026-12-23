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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProvider;
import io.github.lorexoff.keycloak.email.core.ComposedMessage;
import io.github.lorexoff.keycloak.email.core.EmailAddresses;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;

import org.jboss.logging.Logger;

import static org.keycloak.utils.StringUtil.isNotBlank;

/**
 * Sends Keycloak's transactional email through the Amazon SES v2 API, authenticated with AWS SigV4.
 * <p>
 * The reason this exists is authentication, not transport. Keycloak's SMTP sender can already reach
 * SES — through the SMTP interface, which requires a dedicated, long-lived SMTP username and password
 * derived from an IAM user's secret key. That credential cannot be an assumed role, cannot be rotated
 * by AWS, and has to be stored somewhere in the identity provider that is meant to hold no static
 * secrets. Signing the API call instead lets the server use whatever credential its platform already
 * gives it: an EKS service account, an ECS task role, an EC2 instance profile, or — where there is no
 * role to assume — an IAM user's key pair supplied through the standard AWS environment variables.
 * <p>
 * Everything a recipient can observe is unchanged from the SMTP sender: the same
 * {@code multipart/alternative} message, the same headers, built from the same realm SMTP settings.
 * Only the transport differs.
 */
public class AwsSesEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(AwsSesEmailSenderProvider.class);

    /**
     * {@code envelopeFrom} maps only partially onto SES; warning about it on every send would be
     * noise, and warning never would leave the gap undiscovered, so it is said once per server.
     */
    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    private final SesClient client;
    private final Clock clock;

    AwsSesEmailSenderProvider(AwsSesConfig sesConfig, SesClient client, HttpTransport transport, Clock clock) {
        super(AwsSesConfig.SERVICE_NAME, transport, sesConfig.timeouts());
        this.client = client;
        this.clock = clock;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        return "messageId=" + client.sendEmail(transport, message, feedbackForwardingAddress(realmConfig),
                timeouts.connectMillis(), timeouts.readMillis(), clock.instant());
    }

    @Override
    public void validate(Map<String, String> config) throws EmailException {
        super.validate(config);
        if (isNotBlank(config.get("envelopeFrom"))) {
            EmailAddresses.requireSendable(AwsSesConfig.SERVICE_NAME, config.get("envelopeFrom"), "envelope-from");
        }
    }

    private String feedbackForwardingAddress(Map<String, String> config) throws EmailException {
        String envelopeFrom = config.get("envelopeFrom");
        if (!isNotBlank(envelopeFrom)) {
            return null;
        }
        // Validated and converted like every other address rather than passed through: validate() is
        // not called at all on servers older than 26.2.8, so this is the only check an internationalised
        // or malformed envelope-from gets before it reaches AWS.
        String sendable = EmailAddresses.requireSendable(AwsSesConfig.SERVICE_NAME, envelopeFrom, "envelope-from");
        if (ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which Amazon SES honours only for bounce and"
                    + " complaint routing: the SMTP envelope sender is fixed by the sending identity's MAIL FROM"
                    + " domain, so SPF alignment cannot be driven from the realm over the SES API. The address must"
                    + " itself be a verified SES identity or SES will refuse the message.");
        }
        return sendable;
    }
}
