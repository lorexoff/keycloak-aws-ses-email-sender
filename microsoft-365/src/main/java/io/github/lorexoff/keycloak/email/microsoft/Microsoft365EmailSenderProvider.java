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

import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProvider;
import io.github.lorexoff.keycloak.email.core.ComposedMessage;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;

import org.jboss.logging.Logger;

import static org.keycloak.utils.StringUtil.isNotBlank;

/**
 * Sends realm email from an Exchange Online mailbox with Microsoft Graph's
 * <a href="https://learn.microsoft.com/en-us/graph/api/user-sendmail">sendMail</a>.
 * <p>
 * The message goes as MIME because the JSON form has a single body: it cannot carry the text and the HTML that
 * Keycloak renders. The price is that Exchange Online keeps a copy in Sent Items, which only the JSON form can
 * switch off.
 */
public final class Microsoft365EmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(Microsoft365EmailSenderProvider.class);

    /** Once per server: on every send it would be noise. */
    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    private final Microsoft365Config config;

    Microsoft365EmailSenderProvider(Microsoft365Config config, HttpTransport transport) {
        super(Microsoft365Config.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        if (isNotBlank(realmConfig.get("envelopeFrom")) && ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: Exchange Online sets the envelope"
                    + " sender itself, for the mailbox that sends.");
        }

        AccessToken token = config.tokens().get(transport, timeouts);
        String clientRequestId = UUID.randomUUID().toString();
        TransportResponse response = transport.send(Microsoft365Config.SERVICE_NAME, new TransportRequest("POST",
                config.sendMailUri(),
                Map.of("Authorization", token.bearer(),
                        "Content-Type", "text/plain",
                        "client-request-id", clientRequestId),
                Base64.getEncoder().encode(message.mime()), timeouts.connectMillis(), timeouts.readMillis()));
        if (response.status() == 401) {
            // The next email gets a new token. This one fails: nothing is ever sent twice.
            config.tokens().invalidate(token);
        }
        if (!response.isSuccessful()) {
            throw new EmailException(GraphErrorResponse.parse(response).describe());
        }
        // Exchange Online has the email by now: failing without the id would make the user ask for a second one.
        String requestId = response.header("request-id");
        return "request-id=" + (isNotBlank(requestId) ? ServiceText.safe(requestId) : "unknown")
                + " client-request-id=" + clientRequestId;
    }
}
