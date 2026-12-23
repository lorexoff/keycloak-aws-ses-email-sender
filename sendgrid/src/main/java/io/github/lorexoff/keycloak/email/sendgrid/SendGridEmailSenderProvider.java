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
package io.github.lorexoff.keycloak.email.sendgrid;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProvider;
import io.github.lorexoff.keycloak.email.core.ComposedMessage;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;

import com.fasterxml.jackson.databind.JsonNode;
import org.jboss.logging.Logger;

import static org.keycloak.utils.StringUtil.isNotBlank;

/** Sends Keycloak's transactional email through the SendGrid v3 Mail Send API. */
class SendGridEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(SendGridEmailSenderProvider.class);

    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    private final SendGridConfig config;

    SendGridEmailSenderProvider(SendGridConfig config, HttpTransport transport) {
        super(SendGridConfig.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        if (isNotBlank(realmConfig.get("envelopeFrom")) && ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: SendGrid sets the envelope sender"
                    + " itself, from the authenticated domain, and receives the bounces.");
        }
        TransportResponse response = transport.send(SendGridConfig.SERVICE_NAME, TransportRequest.postJson(
                config.endpoint(), Map.of("Authorization", "Bearer " + config.apiKey().value()), payload(message),
                timeouts));
        if (!response.isSuccessful()) {
            throw refusal(response);
        }
        // Not an error when it is missing: SendGrid has accepted the message, so it will arrive.
        String messageId = response.header("X-Message-ID");
        return "messageId=" + (isNotBlank(messageId) ? ServiceText.safe(messageId) : "unknown");
    }

    private static Map<String, Object> payload(ComposedMessage message) {
        List<Map<String, String>> content = new ArrayList<>();
        // SendGrid requires text/plain to come first.
        addContent(content, "text/plain", message.textBody());
        addContent(content, "text/html", message.htmlBody());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", mailbox(message.fromAddress(), message.fromDisplayName()));
        payload.put("reply_to", mailbox(message.replyToAddress(), message.replyToDisplayName()));
        payload.put("personalizations", List.of(Map.of("to", List.of(mailbox(message.recipient(), null)))));
        payload.put("subject", message.subject());
        payload.put("content", content);
        // The account's settings would otherwise rewrite the action links or add content.
        Map<String, Object> off = Map.of("enable", false);
        payload.put("tracking_settings", Map.of("click_tracking", Map.of("enable", false, "enable_text", false),
                "open_tracking", off, "subscription_tracking", off, "ganalytics", off));
        payload.put("mail_settings", Map.of("footer", off));
        return payload;
    }

    private static void addContent(List<Map<String, String>> content, String type, String value) {
        if (value != null && !value.isEmpty()) {
            content.add(Map.of("type", type, "value", value));
        }
    }

    private static Map<String, String> mailbox(String address, String name) {
        return name == null ? Map.of("email", address) : Map.of("email", address, "name", name);
    }

    private static EmailException refusal(TransportResponse response) {
        int status = response.status();
        JsonNode body = response.json();
        List<String> errors = new ArrayList<>();
        for (JsonNode error : body.path("errors")) {
            String text = error.path("message").asText("");
            String field = error.path("field").asText(null);
            if (isNotBlank(field)) {
                text = field + ": " + text;
            }
            if (!text.isBlank()) {
                errors.add(text);
            }
        }
        String errorId = ServiceText.safe(body.path("id").asText(null));
        // The status and the error id only: the text can name a recipient.
        logger.warnf("SendGrid refused an email: status=%d errorId=%s", status, errorId == null ? "none" : errorId);

        StringBuilder description = new StringBuilder("SendGrid rejected the message (HTTP ").append(status).append(')');
        if (!errors.isEmpty()) {
            description.append(": ").append(ServiceText.safe(String.join("; ", errors)));
        }
        if (status == 429 || status >= 500) {
            description.append(" [temporary: try again later]");
        }
        if (isNotBlank(errorId)) {
            description.append(" [error-id: ").append(errorId).append(']');
        }
        return new EmailException(description.toString());
    }
}
