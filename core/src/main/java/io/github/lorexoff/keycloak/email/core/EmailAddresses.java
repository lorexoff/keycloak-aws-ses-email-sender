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

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.keycloak.email.EmailException;
import org.keycloak.utils.EmailValidationUtil;

/** Decides which addresses may be sent to a service, and keeps addresses out of the text that is logged. */
public final class EmailAddresses {

    /**
     * What Keycloak's validation accepts in a local part without quotes, of ASCII, for use in a character class.
     */
    static final String LOCAL_PART_CHARACTERS = "A-Za-z0-9!#$%&'*+/=?^_`{|}~.-";

    /**
     * The first alternative is a local part with a quoted string, which can contain another address. Neither
     * starts with an apostrophe: before an address it is nearly always an opening quote, and it reveals nothing.
     */
    private static final Pattern ADDRESS = Pattern.compile(
            "(?:(?:(?!')[" + LOCAL_PART_CHARACTERS + "]*\\.)?\"(?:[^\"\\\\]|\\\\.)*+\""
                    + "(?:\\.[" + LOCAL_PART_CHARACTERS + "]+)?"
                    + "|(?!')[" + LOCAL_PART_CHARACTERS + "]+)"
                    + "@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private EmailAddresses() {
    }

    /**
     * Validates an address and returns the form that can actually be sent.
     * <p>
     * A non-ASCII address is refused here with a message that says why, instead of coming back later as
     * an opaque rejection from the service. Amazon SES, for one, only takes 7-bit ASCII addresses ("the
     * email address string must be 7-bit ASCII") and does not implement SMTPUTF8.
     * <p>
     * An internationalised domain is refused rather than converted to punycode. {@link java.net.IDN}
     * implements IDNA2003, which maps some domains onto different ones ({@code straße.de} becomes
     * {@code strasse.de}), so a converted address could deliver a password reset to someone else's
     * domain (CVE-2026-133227, fixed the same way in Keycloak 26.8.3). An administrator who needs such
     * a domain configures its ASCII-compatible form ({@code xn--…}), which is accepted as it is.
     * <p>
     * A quoted local part is refused although RFC 5322 and Keycloak allow it, because it can contain commas,
     * angle brackets and a whole second address ({@code "someone@other.example,x"@company.example}). The
     * {@code To} header and the recipient fields of several APIs are comma-separated lists, so a reader that
     * does not honour the quotes would send a password reset to an address chosen by whoever registered.
     * Without quotes, Keycloak's validation leaves only dots and characters that separate nothing.
     *
     * @param serviceName the service's display name, for the error message
     * @param role        what the address is for ({@code sender}, {@code recipient}…), for the error message
     */
    public static String requireSendable(String serviceName, String address, String role) throws EmailException {
        if (address == null || address.isBlank()) {
            throw new EmailException("No " + role + " address configured");
        }
        if (!EmailValidationUtil.isValidEmail(address)) {
            throw new EmailException("Invalid " + role + " address '" + forMessage(address) + "'");
        }
        if (address.indexOf('"') >= 0) {
            throw new EmailException("Invalid " + role + " address '" + forMessage(address)
                    + "': a quoted local part is not supported");
        }
        String domain = address.substring(address.lastIndexOf('@') + 1);
        if (!isAscii(domain)) {
            throw new EmailException("The " + serviceName + " email sender does not support"
                    + " internationalised (non 7-bit ASCII) " + role + " domains, but '"
                    + forMessage(address) + "' has one. Configure the address"
                    + " with the ASCII-compatible form of its domain (xn--...)");
        }
        if (!isAscii(address)) {
            throw new EmailException("The " + serviceName + " email sender does not support"
                    + " internationalised (non 7-bit ASCII) " + role + " addresses, but '"
                    + forMessage(address) + "' has a local part"
                    + " that cannot be expressed in ASCII");
        }
        return address;
    }

    /**
     * Removes anything address-shaped from a service's error text.
     * <p>
     * The text itself is what makes a failure actionable — "Email address is not verified" tells an
     * administrator exactly what to fix — but it names the recipient, and this message does not stay
     * in the administrator's browser: the callers of the email SPI log the whole exception, so
     * without this the address ends up in the server log for every failed send.
     * <p>
     * It removes too much rather than too little: the path of a URL right before the address can belong to
     * it, and goes too. An opening apostrophe stays, so an address in single quotes keeps both of them.
     */
    public static String redact(String message) {
        return ADDRESS.matcher(message).replaceAll("<address redacted>");
    }

    /**
     * Renders a rejected address for an error message.
     * <p>
     * The address is only ever quoted back when it has already been refused, which is exactly
     * the case where it may contain line breaks: this message reaches the server log, and a raw CR or
     * LF in it would let the offending value forge a log line of its own.
     */
    private static String forMessage(String address) {
        String sanitized = address.length() > 120 ? address.substring(0, 120) + "…" : address;
        return sanitized.replaceAll("[\\p{Cntrl}]", "?");
    }

    private static boolean isAscii(String value) {
        return StandardCharsets.US_ASCII.newEncoder().canEncode(value);
    }
}
