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

package io.github.lorexoff.keycloak.email.resend;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProvider;
import io.github.lorexoff.keycloak.email.core.ComposedMessage;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import com.fasterxml.jackson.databind.JsonNode;
import org.jboss.logging.Logger;
import org.keycloak.email.EmailException;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends Keycloak's transactional email through {@code POST /emails} of the Resend API.
 * <p>
 * The API takes no complete MIME message, so the sender, the recipient, the subject and the bodies go as
 * separate fields.
 */
public class ResendEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(ResendEmailSenderProvider.class);

    /** Said once per server: on every send it would be noise. */
    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    /** Resend answers 403 to a request without one. */
    static final String USER_AGENT = "keycloak-email-sender-resend";

    private final ResendConfig config;

    ResendEmailSenderProvider(ResendConfig config, HttpTransport transport) {
        super(ResendConfig.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        String envelopeFrom = realmConfig.get("envelopeFrom");
        if (envelopeFrom != null && !envelopeFrom.isBlank()
                && ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: Resend sets the envelope"
                    + " sender itself, from the return path of the verified domain.");
        }

        Map<String, String> headers = Map.of(
                "Authorization", "Bearer " + config.apiKey().value(),
                "User-Agent", USER_AGENT,
                "Idempotency-Key", UUID.randomUUID().toString());
        TransportResponse response = transport.send(ResendConfig.SERVICE_NAME, TransportRequest.postJson(
                URI.create(config.endpoint() + "/emails"), headers, payload(message), timeouts));
        if (!response.isSuccessful()) {
            throw refusal(response);
        }
        // Resend has the email by now: failing here would make the user ask for a second one.
        String id = response.json().path("id").asText("");
        return "id=" + (id.isBlank() ? "unknown" : ServiceText.safe(id));
    }

    private static Map<String, Object> payload(ComposedMessage message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", message.fromMailbox());
        payload.put("to", List.of(message.recipient()));
        payload.put("reply_to", message.replyToMailbox());
        payload.put("subject", message.subject());
        if (message.htmlBody() != null) {
            payload.put("html", message.htmlBody());
        }
        // Without a text field Resend derives a text part from the HTML; an empty one stops it.
        payload.put("text", message.textBody() == null ? "" : message.textBody());
        return payload;
    }

    private static EmailException refusal(TransportResponse response) {
        JsonNode body = response.json();
        int status = response.status();
        String name = ServiceText.safe(body.path("name").asText(null));
        String text = ServiceText.safe(body.path("message").asText(null));

        // The message can name a recipient, so the log line has only the status and the error name.
        logger.warnf("Resend refused an email: status=%d error=%s", status, name == null ? "unknown" : name);

        StringBuilder description = new StringBuilder("Resend rejected the message (HTTP ").append(status);
        if (name != null) {
            description.append(", ").append(name);
        }
        description.append(')');
        if (text != null) {
            description.append(": ").append(text);
        }
        if ("daily_quota_exceeded".equals(name) || "monthly_quota_exceeded".equals(name)) {
            description.append(" [the account's sending quota is used up]");
        } else if (status == 429 || status >= 500) {
            description.append(" [temporary: the same email can succeed later]");
        }
        return new EmailException(description.toString());
    }
}
