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

import java.util.regex.Pattern;

/** Makes text that came from a service, or from a realm, safe to place in a message, a log line or a header. */
public final class ServiceText {

    static final int MAX_LENGTH = 500;

    /** Unicode's line and paragraph separators too: log viewers break lines on them. */
    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]+");

    /**
     * The part of an address that a cut can leave at the end, where redaction no longer recognises it. The
     * second half is a quoted string, closed or not. A quote near the cut can also be an ordinary one, so the
     * length of a local part (64) bounds how much text is lost to it.
     */
    private static final Pattern CUT_ADDRESS = Pattern.compile("(?s)[@" + EmailAddresses.LOCAL_PART_CHARACTERS + "]*"
            + "(?:\"(?:[^\"\\\\]|\\\\.){0,64}+(?:\\\\?|\"[@" + EmailAddresses.LOCAL_PART_CHARACTERS + "]*))?\\z");

    private ServiceText() {
    }

    /**
     * A service's error text, for an {@code EmailException} and for the log: addresses redacted, each run of
     * control characters replaced with a space, and at most {@value #MAX_LENGTH} characters.
     *
     * @return {@code null} when {@code text} is {@code null}
     */
    public static String safe(String text) {
        if (text == null) {
            return null;
        }
        boolean cut = text.length() > MAX_LENGTH;
        // Cut before the regular expressions run: the peer chooses the length, up to a megabyte.
        String bounded = cut ? CUT_ADDRESS.matcher(text.substring(0, MAX_LENGTH)).replaceFirst("") : text;
        String safe = EmailAddresses.redact(withoutControlCharacters(bounded));
        // Redacting a short address makes the text longer.
        return cut || safe.length() > MAX_LENGTH
                ? safe.substring(0, Math.min(safe.length(), MAX_LENGTH - 1)) + "…"
                : safe;
    }

    static String withoutControlCharacters(String text) {
        return CONTROL_CHARACTERS.matcher(text).replaceAll(" ");
    }
}
