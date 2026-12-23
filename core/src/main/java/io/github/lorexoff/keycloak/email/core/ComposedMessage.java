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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;

import org.keycloak.email.EmailException;

import static org.keycloak.utils.StringUtil.isNotBlank;

/**
 * One realm email, ready for a service's API: the raw MIME bytes for a service that takes a complete
 * message, and the validated parts they were built from for a service that takes structured fields.
 * <p>
 * Everything about the message construction mirrors Keycloak's SMTP sender
 * ({@code DefaultEmailSenderProvider}) deliberately: same {@code multipart/alternative} with the
 * text part first, same RFC 2047 subject encoding, same rule that {@code Reply-To} defaults to the
 * {@code From} address, same raw {@code To} header. Switching a realm from SMTP to a service's API must
 * change the transport and nothing a recipient can see.
 */
public final class ComposedMessage {

    /** The display names that need no quotes: words of letters, digits and harmless punctuation. */
    private static final Pattern PLAIN_NAME =
            Pattern.compile("[\\p{L}\\p{M}\\p{N}_'&+-]+( [\\p{L}\\p{M}\\p{N}_'&+-]+)*");

    private final InternetAddress from;
    private final InternetAddress replyTo;
    private final String recipient;
    private final String subject;
    private final String textBody;
    private final String htmlBody;
    private final byte[] mime;

    private ComposedMessage(InternetAddress from, InternetAddress replyTo, String recipient, String subject,
                            String textBody, String htmlBody, byte[] mime) {
        this.from = from;
        this.replyTo = replyTo;
        this.recipient = recipient;
        this.subject = subject;
        this.textBody = textBody;
        this.htmlBody = htmlBody;
        this.mime = mime;
    }

    /**
     * The exact string used as the MIME {@code From} header, for a service that takes the sender as a
     * parameter next to the raw message, such as SES's {@code FromEmailAddress}.
     * <p>
     * Both come from this one object rather than from two separate renderings of the configuration:
     * AWS documents the parameter as the envelope sender and the header as the message header, but
     * never documents what happens when the two disagree — nor which identity IAM authorises then.
     * Deriving both from a single {@link InternetAddress} removes the question instead of betting on
     * an answer.
     */
    public String fromHeaderValue() {
        return from.toString();
    }

    public String fromAddress() {
        return from.getAddress();
    }

    /**
     * The sender's display name, unencoded and on one line, or {@code null} when the realm sets none.
     * <p>
     * The MIME header needs no such cleaning, because its folding keeps a line break inside the header. A
     * service that builds its own header from this name may not be as careful.
     */
    public String fromDisplayName() {
        return displayName(from);
    }

    /**
     * The sender as {@code Name <address>}, for a service that takes both in one string of a JSON body. The
     * name is quoted as RFC 5322 requires but not RFC 2047-encoded: the JSON is already UTF-8, and an encoded
     * word could reach the recipient as text.
     */
    public String fromMailbox() {
        return mailbox(from);
    }

    /** The single envelope recipient, identical to the {@code To} header. */
    public String recipient() {
        return recipient;
    }

    /** The reply address, which is the sender's when the realm sets none, as in the {@code Reply-To} header. */
    public String replyToAddress() {
        return replyTo.getAddress();
    }

    /** The display name that goes with {@link #replyToAddress()}, as {@link #fromDisplayName()} renders it. */
    public String replyToDisplayName() {
        return displayName(replyTo);
    }

    /** The reply address in the form of {@link #fromMailbox()}. */
    public String replyToMailbox() {
        return mailbox(replyTo);
    }

    private static String displayName(InternetAddress address) {
        String name = address.getPersonal();
        String clean = name == null ? "" : ServiceText.withoutControlCharacters(name).strip();
        return clean.isEmpty() ? null : clean;
    }

    private static String mailbox(InternetAddress address) {
        String name = displayName(address);
        if (name == null) {
            return address.getAddress();
        }
        String phrase = PLAIN_NAME.matcher(name).matches() ? name
                : '"' + name.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
        return phrase + " <" + address.getAddress() + ">";
    }

    /**
     * The subject as Keycloak rendered it. Unlike the MIME header it is neither encoded nor folded, so it
     * can contain line breaks: place it only where the format escapes them, never in a header.
     */
    public String subject() {
        return subject;
    }

    /** The plain text body as Keycloak rendered it, or {@code null} when there is none. */
    public String textBody() {
        return textBody;
    }

    /** The HTML body as Keycloak rendered it, or {@code null} when there is none. */
    public String htmlBody() {
        return htmlBody;
    }

    /** The complete message, with every line ending in CRLF. */
    public byte[] mime() {
        return mime.clone();
    }

    /**
     * @param serviceName the service's display name, for the error messages about addresses
     * @param config      the realm's email settings
     */
    public static ComposedMessage compose(String serviceName, Map<String, String> config, String address,
                                          String subject, String textBody, String htmlBody) throws EmailException {
        String fromAddress = EmailAddresses.requireSendable(serviceName, config.get("from"), "sender");
        String recipient = EmailAddresses.requireSendable(serviceName, address, "recipient");

        Properties properties = new Properties();
        // Without mail.from, saveChanges() builds the Message-ID from
        // InetAddress.getLocalHost().getHostName(): a blocking reverse lookup on every email whose
        // result — the container's internal hostname — then travels to the recipient.
        properties.setProperty("mail.from", fromAddress);
        Session session = Session.getInstance(properties);

        try {
            InternetAddress from = toInternetAddress(fromAddress, config.get("fromDisplayName"));

            MimeMessage message = new MimeMessage(session);
            message.setFrom(from);

            InternetAddress replyTo = from;
            if (isNotBlank(config.get("replyTo"))) {
                String replyToAddress = EmailAddresses.requireSendable(serviceName, config.get("replyTo"), "reply-to");
                replyTo = toInternetAddress(replyToAddress, config.get("replyToDisplayName"));
            }
            message.setReplyTo(new Address[]{replyTo});

            message.setHeader("To", recipient);
            message.setSubject(MimeUtility.encodeText(subject, StandardCharsets.UTF_8.name(), null));
            message.setContent(multipartBody(textBody, htmlBody));
            message.saveChanges();
            message.setSentDate(new Date());

            return new ComposedMessage(from, replyTo, recipient, subject, textBody, htmlBody, serialize(message));
        } catch (UnsupportedEncodingException e) {
            throw new EmailException("Failed to encode email address", e);
        } catch (AddressException e) {
            throw new EmailException("Invalid email address format", e);
        } catch (MessagingException | IOException e) {
            throw new EmailException("Failed to compose the email message", e);
        }
    }

    private static byte[] serialize(Message message) throws IOException, MessagingException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (OutputStream out = new CrlfNormalizingOutputStream(buffer)) {
            message.writeTo(out);
        }
        return buffer.toByteArray();
    }

    private static Multipart multipartBody(String textBody, String htmlBody) throws MessagingException {
        Multipart multipart = new MimeMultipart("alternative");
        if (textBody != null) {
            MimeBodyPart textPart = new MimeBodyPart();
            textPart.setText(textBody, StandardCharsets.UTF_8.name());
            multipart.addBodyPart(textPart);
        }
        if (htmlBody != null) {
            MimeBodyPart htmlPart = new MimeBodyPart();
            htmlPart.setContent(htmlBody, "text/html; charset=UTF-8");
            multipart.addBodyPart(htmlPart);
        }
        return multipart;
    }

    private static InternetAddress toInternetAddress(String email, String displayName)
            throws UnsupportedEncodingException, AddressException {
        if (displayName == null || displayName.trim().isEmpty()) {
            return new InternetAddress(email);
        }
        return new InternetAddress(email, displayName, StandardCharsets.UTF_8.name());
    }
}
