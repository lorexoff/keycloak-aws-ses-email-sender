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
package io.github.lorexoff.keycloak.email.mailgun;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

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

/**
 * Sends the message Keycloak composed, byte for byte, through Mailgun's {@code messages.mime} operation,
 * with every kind of tracking switched off so that Mailgun leaves the action links alone.
 */
public class MailgunEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(MailgunEmailSenderProvider.class);

    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    private static final List<String> TRACKING = List.of("o:tracking", "o:tracking-clicks", "o:tracking-opens");

    private final MailgunConfig config;
    private final Supplier<String> boundaries;

    MailgunEmailSenderProvider(MailgunConfig config, HttpTransport transport, Supplier<String> boundaries) {
        super(MailgunConfig.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
        this.boundaries = boundaries;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        if (isNotBlank(realmConfig.get("envelopeFrom")) && ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: Mailgun sets the SMTP envelope"
                    + " sender itself, on the sending domain");
        }
        byte[] mime = message.mime();
        // ISO-8859-1 maps every byte to one character, so this finds the boundary in any content.
        String content = new String(mime, StandardCharsets.ISO_8859_1);
        String boundary = boundaries.get();
        while (content.contains(boundary)) {
            boundary = boundaries.get();
        }
        String credentials = Base64.getEncoder()
                .encodeToString(("api:" + config.apiKey().value()).getBytes(StandardCharsets.US_ASCII));
        TransportResponse response = transport.send(MailgunConfig.SERVICE_NAME, new TransportRequest("POST",
                config.sendUri(),
                Map.of("Authorization", "Basic " + credentials,
                        "Content-Type", "multipart/form-data; boundary=" + boundary),
                form(boundary, message.recipient(), mime), timeouts.connectMillis(), timeouts.readMillis()));
        if (!response.isSuccessful()) {
            throw refusal(response);
        }
        return reference(response);
    }

    private static byte[] form(String boundary, String recipient, byte[] mime) {
        StringBuilder head = new StringBuilder();
        field(head, boundary, "to", recipient);
        TRACKING.forEach(option -> field(head, boundary, option, "no"));
        head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"message\"; filename=\"message.mime\"\r\n")
                .append("Content-Type: message/rfc822\r\n\r\n");

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(head.toString().getBytes(StandardCharsets.UTF_8));
        body.writeBytes(mime);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    private static void field(StringBuilder form, String boundary, String name, String value) {
        form.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(name).append("\"\r\n\r\n")
                .append(value).append("\r\n");
    }

    /** Mailgun documents no error code and no request id: the status and its text are all there is. */
    private static EmailException refusal(TransportResponse response) {
        int status = response.status();
        JsonNode body = response.json();
        String text = body.path("message").asText(null);
        if (!body.isObject()) {
            // Plain text such as "Forbidden" says something; the HTML page of a proxy does not.
            String plain = response.bodyAsString().strip();
            text = plain.isEmpty() || plain.startsWith("<") ? null : plain;
        }
        StringBuilder description = new StringBuilder("Mailgun rejected the message (HTTP ").append(status).append(')');
        if (text != null) {
            description.append(": ").append(ServiceText.safe(text));
        }
        // 420 is Mailgun's own status for the recipient rate limit of the send operations.
        if (status == 420 || status == 429) {
            description.append(" [temporary: Mailgun is limiting the sending rate, try again later]");
        } else if (status >= 500) {
            description.append(" [temporary: Mailgun failed to handle the request, try again later]");
        }
        logger.warnf("Mailgun refused an email: status=%d", status);
        return new EmailException(description.toString());
    }

    /**
     * The id looks like an address, {@code <local@host>}, which {@link ServiceText#safe} would redact whole,
     * so only the part before the {@code @} is kept.
     */
    private String reference(TransportResponse response) {
        String id = response.json().path("id").asText("").strip();
        if (id.startsWith("<")) {
            id = id.substring(1);
        }
        int at = id.indexOf('@');
        if (at >= 0) {
            id = id.substring(0, at);
        }
        return "messageId=" + (id.isEmpty() ? "unknown" : ServiceText.safe(id)) + ", domain=" + config.domain();
    }
}
