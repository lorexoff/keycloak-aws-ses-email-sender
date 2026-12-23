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

/**
 * An API key, a client secret or a token, which prints as nothing.
 * <p>
 * Surrounding whitespace is dropped, because a secret mounted as a file or copied from a console ends
 * with a newline. What is left must be printable ASCII: it goes into an HTTP header, where a line break
 * would start another header.
 */
public record Secret(String value) {

    /** @throws IllegalArgumentException when the value cannot be used; the message does not quote it */
    public Secret {
        value = value.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("is empty");
        }
        if (!value.chars().allMatch(c -> c >= 0x20 && c <= 0x7e)) {
            throw new IllegalArgumentException("contains a character that is not printable ASCII");
        }
    }

    @Override
    public String toString() {
        return "<secret>";
    }
}
