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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MailgunEmailSenderProviderTest {

    private static final String KEY = "fake-mailgun-key";
    private static final String RECIPIENT = "user@example.org";
    private static final URI SEND_URI = URI.create("https://api.mailgun.net/v3/mg.example.com/messages.mime");

    private final FakeTransport transport = new FakeTransport();
    private final Deque<String> boundaries = new ArrayDeque<>(List.of("boundary-1"));
    private final Map<String, String> realm = new HashMap<>(Map.of("from", "noreply@example.com"));
    private final MailgunEmailSenderProvider sender = new MailgunEmailSenderProvider(
            new MailgunConfig(new Secret(KEY), "mg.example.com", "us", SEND_URI, new Timeouts(1000, 2000)),
            transport, boundaries::remove);

    private void send(String text, String html) throws EmailException {
        sender.send(realm, RECIPIENT, "Reset your password", text, html);
    }

    private static String head(String boundary) {
        StringBuilder head = new StringBuilder("--" + boundary + "\r\nContent-Disposition: form-data; name=\"to\""
                + "\r\n\r\n" + RECIPIENT + "\r\n");
        for (String option : List.of("o:tracking", "o:tracking-clicks", "o:tracking-opens")) {
            head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(option)
                    .append("\"\r\n\r\nno\r\n");
        }
        return head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"message\";"
                + " filename=\"message.mime\"\r\nContent-Type: message/rfc822\r\n\r\n").toString();
    }

    /** The message part, after checking every other byte of the body. */
    private byte[] mime(String boundary) {
        byte[] body = transport.lastRequest().body();
        String text = new String(body, StandardCharsets.ISO_8859_1);
        String head = head(boundary);
        String tail = "\r\n--" + boundary + "--\r\n";
        assertThat(text.substring(0, head.length()), is(head));
        assertThat(text.substring(text.length() - tail.length()), is(tail));
        return text.substring(head.length(), text.length() - tail.length()).getBytes(StandardCharsets.ISO_8859_1);
    }

    private MimeMessage message() throws MessagingException {
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(mime("boundary-1")));
    }

    private static List<String> parts(MimeMessage message) throws MessagingException, IOException {
        Multipart multipart = (Multipart) message.getContent();
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < multipart.getCount(); i++) {
            String type = multipart.getBodyPart(i).getContentType();
            parts.add(type.substring(0, type.indexOf(';')) + " " + multipart.getBodyPart(i).getContent());
        }
        return parts;
    }

    @Test
    void postsTheRawMessageWithTrackingOff() throws Exception {
        transport.respondWith(200, "{\"id\":\"<1.2@mg.example.com>\",\"message\":\"Queued\"}");

        send("Text body", "<p>HTML body</p>");

        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri(), is(SEND_URI));
        assertThat(request.headers(), is(Map.of(
                "Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString(("api:" + KEY).getBytes(StandardCharsets.US_ASCII)),
                "Content-Type", "multipart/form-data; boundary=boundary-1")));
        assertThat(request.connectTimeoutMillis(), is(1000));
        assertThat(request.readTimeoutMillis(), is(2000));
        MimeMessage message = message();
        assertThat(message.getHeader("To", null), is(RECIPIENT));
        assertThat(message.getHeader("Reply-To", null), is("noreply@example.com"));
        assertThat(parts(message), contains("text/plain Text body", "text/html <p>HTML body</p>"));
        assertThat(new String(mime("boundary-1"), StandardCharsets.ISO_8859_1).replace("\r\n", ""),
                not(containsString("\n")));
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void sendsOnlyTheBodyThatExists() throws Exception {
        transport.respondWith(200, "{}").respondWith(200, "{}");

        send("Text body", null);
        assertThat(parts(message()), contains("text/plain Text body"));

        boundaries.add("boundary-1");
        send(null, "<p>HTML body</p>");
        assertThat(parts(message()), contains("text/html <p>HTML body</p>"));
    }

    @Test
    void keepsDisplayNamesAndReplyTo() throws Exception {
        realm.put("fromDisplayName", "Acme, \"Identity\" Società");
        realm.put("replyTo", "help@example.com");
        realm.put("replyToDisplayName", "Aiuto è qui");
        transport.respondWith(200, "{}");

        send("Text body", null);

        MimeMessage message = message();
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getPersonal(), is("Acme, \"Identity\" Società"));
        assertThat(from.getAddress(), is("noreply@example.com"));
        InternetAddress replyTo = (InternetAddress) message.getReplyTo()[0];
        assertThat(replyTo.getPersonal(), is("Aiuto è qui"));
        assertThat(replyTo.getAddress(), is("help@example.com"));
    }

    @Test
    void choosesABoundaryThatIsNotInTheMessage() throws Exception {
        boundaries.clear();
        boundaries.addAll(List.of("collides", "boundary-2"));
        transport.respondWith(200, "{}");

        send("This text collides", null);

        assertThat(transport.lastRequest().headers().get("Content-Type"),
                is("multipart/form-data; boundary=boundary-2"));
        assertThat(new String(mime("boundary-2"), StandardCharsets.ISO_8859_1), containsString("collides"));
    }

    @Test
    void logsTheIdWithoutItsAddressShape() throws Exception {
        boundaries.addAll(List.of("boundary-2", "boundary-3"));
        transport.respondWith(200, "{\"id\":\"<20261223.1.ABC@mg.example.com>\",\"message\":\"Queued\"}")
                .respondWith(200, "{\"message\":\"Queued\"}")
                .respondWith(200, "<html></html>");

        try (CapturedLog log = new CapturedLog(MailgunEmailSenderProvider.class)) {
            send("Text body", null);
            send("Text body", null);
            send("Text body", null);

            assertThat(log.lines(), contains(
                    "DEBUG Mailgun accepted an email for delivery (messageId=20261223.1.ABC, domain=mg.example.com)",
                    "DEBUG Mailgun accepted an email for delivery (messageId=unknown, domain=mg.example.com)",
                    "DEBUG Mailgun accepted an email for delivery (messageId=unknown, domain=mg.example.com)"));
        }
    }

    private String refusal(int status, String body) {
        boundaries.clear();
        boundaries.add("boundary-1");
        transport.respondWith(status, body);
        int before = transport.requestCount();
        try (CapturedLog log = new CapturedLog(MailgunEmailSenderProvider.class)) {
            String message = assertThrows(EmailException.class, () -> send("Text body", null)).getMessage();

            assertThat(transport.requestCount(), is(before + 1));
            assertThat(log.lines(), contains("WARN Mailgun refused an email: status=" + status));
            assertThat(message, allOf(not(containsString(KEY)), not(containsString(RECIPIENT))));
            return message;
        }
    }

    @Test
    void reportsTheTextOfARefusal() {
        assertThat(refusal(400, "{\"message\":\"to parameter is not a valid address\"}"),
                is("Mailgun rejected the message (HTTP 400): to parameter is not a valid address"));
        assertThat(refusal(401, "Forbidden"), is("Mailgun rejected the message (HTTP 401): Forbidden"));
        assertThat(refusal(403, "{\"message\":\"Domain " + RECIPIENT + " is\\nnot allowed\"}"),
                is("Mailgun rejected the message (HTTP 403): Domain <address redacted> is not allowed"));
        assertThat(refusal(404, "{\"message\":\"Domain not found\"}"),
                is("Mailgun rejected the message (HTTP 404): Domain not found"));
    }

    @Test
    void marksRateLimitsAndServerErrorsAsTemporary() {
        for (int status : new int[]{420, 429}) {
            assertThat(refusal(status, "{\"message\":\"request limit exceeded\"}"), is("Mailgun rejected the message"
                    + " (HTTP " + status + "): request limit exceeded [temporary: Mailgun is limiting the sending rate,"
                    + " try again later]"));
        }
        assertThat(refusal(500, "{\"message\":\"Internal error\"}"), is("Mailgun rejected the message (HTTP 500):"
                + " Internal error [temporary: Mailgun failed to handle the request, try again later]"));
    }

    @Test
    void stillGivesTheStatusWhenTheBodySaysNothing() {
        assertThat(refusal(502, "<html><body>Bad gateway</body></html>"), is("Mailgun rejected the message (HTTP 502)"
                + " [temporary: Mailgun failed to handle the request, try again later]"));
        assertThat(refusal(400, ""), is("Mailgun rejected the message (HTTP 400)"));
        assertThat(refusal(400, "{\"error\":true}"), is("Mailgun rejected the message (HTTP 400)"));
    }

    @Test
    void doesNotResendAfterALostConnection() {
        transport.failWith(new IOException("Read timed out"));

        String message = assertThrows(EmailException.class, () -> send("Text body", null)).getMessage();

        assertThat(message, is("Could not reach Mailgun at api.mailgun.net: Read timed out"));
        assertThat(transport.requests(), hasSize(1));
    }

    @Test
    void warnsOnceThatTheEnvelopeFromIsIgnored() throws Exception {
        realm.put("envelopeFrom", "bounce@example.net");
        boundaries.add("boundary-2");
        transport.respondWith(200, "{}").respondWith(200, "{}");

        try (CapturedLog log = new CapturedLog(MailgunEmailSenderProvider.class)) {
            send("Text body", null);
            send("Text body", null);

            assertThat(log.lines().stream().filter(line -> line.startsWith("WARN")).toList(), contains(
                    "WARN The realm sets an envelope-from address, which is ignored: Mailgun sets the SMTP envelope"
                            + " sender itself, on the sending domain"));
        }
        assertThat(new String(transport.lastRequest().body(), StandardCharsets.UTF_8),
                not(containsString("bounce@example.net")));
    }
}
