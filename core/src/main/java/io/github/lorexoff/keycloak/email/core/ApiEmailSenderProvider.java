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

package io.github.lorexoff.keycloak.email.core;

import java.util.Map;

import org.keycloak.email.EmailException;
import org.keycloak.email.EmailSenderProvider;
import org.keycloak.models.UserModel;

import org.jboss.logging.Logger;

import static org.keycloak.utils.StringUtil.isNotBlank;

/**
 * Everything around the API call that is the same for every service: from the realm's email settings to
 * one validated {@link ComposedMessage} and the timeouts that apply to it.
 */
public abstract class ApiEmailSenderProvider implements EmailSenderProvider {

    /** Named after the service's class: a server can hold several relocated copies of this one. */
    private final Logger logger = Logger.getLogger(getClass());

    private final String serviceName;
    private final HttpTransport transport;
    private final Timeouts timeouts;

    /**
     * @param serviceName the service's display name, for messages and logs
     * @param timeouts    the server-wide timeouts, which a realm can override
     */
    protected ApiEmailSenderProvider(String serviceName, HttpTransport transport, Timeouts timeouts) {
        this.serviceName = serviceName;
        this.transport = transport;
        this.timeouts = timeouts;
    }

    /**
     * Makes the one API call that sends the message.
     *
     * @param realmConfig the realm's email settings, for what is not already in {@code message}
     * @return how to find the message in the service's logs, such as {@code messageId=…}; it is logged, so
     *         never an address
     */
    protected abstract String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                                      Map<String, String> realmConfig) throws EmailException;

    @Override
    public final void send(Map<String, String> config, UserModel user, String subject, String textBody,
                           String htmlBody) throws EmailException {
        String address = user.getEmail();
        if (address == null) {
            throw new EmailException("No email address configured for the user");
        }
        send(config, address, subject, textBody, htmlBody);
    }

    @Override
    public final void send(Map<String, String> config, String address, String subject, String textBody,
                           String htmlBody) throws EmailException {
        ComposedMessage message = ComposedMessage.compose(serviceName, config, address, subject, textBody, htmlBody);
        String reference = deliver(transport, timeouts.forRealm(config), message, config);

        // No recipient address in the log line: a Keycloak server logs at DEBUG in plenty of
        // deployments, and who was sent a password reset is exactly the sort of thing that should not
        // accumulate there. "Accepted", not "delivered" — a service can accept a message it never delivers.
        logger.debugf("%s accepted an email for delivery (%s)", serviceName, reference);
    }

    /**
     * Static validation of the realm's email settings, called by newer servers when an administrator
     * saves or imports a realm. A service with settings of its own overrides it and calls {@code super}.
     * <p>
     * Declared without {@code @Override} on purpose. {@code EmailSenderProvider.validate} was added
     * to the SPI after 26.0 and — because it was backported — is present in 26.2.8+ and 26.3.3+ but
     * absent from 26.0.x, 26.1.x and 26.3.0–26.3.2. Annotating it would make this class refuse to
     * compile against the older SPI; declaring it plainly satisfies the newer servers, which call it,
     * and is dead weight on the older ones, which do not. A class that omitted it would instead fail
     * with an {@code AbstractMethodError} the first time an administrator saved a realm.
     * <p>
     * Only addresses are checked, and nothing here touches the network: this runs on the realm-update
     * request path, and a realm that sends through an API legitimately has no host, port, user or
     * password to verify.
     */
    public void validate(Map<String, String> config) throws EmailException {
        EmailAddresses.requireSendable(serviceName, config.get("from"), "sender");
        if (isNotBlank(config.get("replyTo"))) {
            EmailAddresses.requireSendable(serviceName, config.get("replyTo"), "reply-to");
        }
    }

    @Override
    public final void close() {
        // The HTTP client belongs to Keycloak's HttpClientProvider and must outlive this provider.
    }
}
