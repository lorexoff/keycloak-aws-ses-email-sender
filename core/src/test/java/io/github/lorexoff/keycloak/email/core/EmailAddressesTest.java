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

import java.util.HashMap;
import java.util.Map;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmailAddressesTest {

    private static final String SERVICE_NAME = "Example Mail";

    /**
     * Keycloak's own validation accepts all of these, so a user can register with one. In a comma-separated
     * recipient field, a reader that ignores the quotes finds a second address in the first.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "\"attacker@evil.example,x\"@company.example",
            "\"a<x@evil.example>\"@company.example",
            "\"a;b\"@company.example",
            "\"a b\"@company.example",
            "\"plain\"@company.example",
            "first.\"a,b\".last@company.example"})
    void refusesAQuotedLocalPartInEveryRole(String address) {
        Map<String, String> asSender = realm("from", address);
        Map<String, String> asReplyTo = realm("replyTo", address);

        assertAll(
                () -> assertThat(refusal(realm("from", "noreply@company.example"), address),
                        is(expected("recipient", address))),
                () -> assertThat(refusal(asSender, "user@company.example"), is(expected("sender", address))),
                () -> assertThat(refusal(asReplyTo, "user@company.example"), is(expected("reply-to", address))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"o'brien+x@company.example", "first.last@company.example"})
    void acceptsAnOrdinaryLocalPartInEveryRole(String address) throws Exception {
        Map<String, String> config = realm("from", address);
        config.put("replyTo", address);

        ComposedMessage message = ComposedMessage.compose(SERVICE_NAME, config, address, "Subject", "text", null);

        assertThat(message.recipient(), is(address));
        assertThat(message.fromAddress(), is(address));
        assertThat(message.replyToAddress(), is(address));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"attacker@evil.example,x\"@company.example",
            "\"a<x@evil.example>\"@company.example",
            "\"john doe\"@company.example",
            "\"a\\\"b,c\"@company.example",
            "first.\"a,b\".last@company.example"})
    void redactsAQuotedAddressWhole(String address) {
        assertThat(EmailAddresses.redact("Invalid \"to\": " + address + " was refused"),
                is("Invalid \"to\": <address redacted> was refused"));
    }

    /** Keycloak accepts all of these characters without quotes, so none of them may stay behind. */
    @ParameterizedTest
    @ValueSource(strings = {
            "o'brien@example.com",
            "!#$%&'*+/=?^_`{|}~.-aZ09@example.com",
            "first.\"a,b\".o'brien@example.com"})
    void redactsEveryCharacterOfALocalPart(String address) {
        assertThat(EmailAddresses.redact("Rejected: " + address + ", sorry"),
                is("Rejected: <address redacted>, sorry"));
    }

    /** Services quote an address this way in ordinary error texts. */
    @ParameterizedTest
    @ValueSource(strings = {
            "'user@example.com'",
            "'o'brien@example.com'",
            "'\"a,b\"@example.com'",
            "'first.\"a,b\".last@example.com'"})
    void keepsTheSingleQuotesAroundAnAddress(String quoted) {
        assertThat(EmailAddresses.redact("The user " + quoted + " is invalid."),
                is("The user '<address redacted>' is invalid."));
    }

    @Test
    void leavesQuotedTextThatIsNotAnAddressAlone() {
        assertThat(EmailAddresses.redact("The \"to\" field of \"alice@example.com\" is not \"valid\""),
                is("The \"to\" field of \"<address redacted>\" is not \"valid\""));
    }

    private static Map<String, String> realm(String key, String address) {
        Map<String, String> config = new HashMap<>(Map.of("from", "noreply@company.example"));
        config.put(key, address);
        return config;
    }

    private static String refusal(Map<String, String> config, String recipient) {
        return assertThrows(EmailException.class,
                () -> ComposedMessage.compose(SERVICE_NAME, config, recipient, "Subject", "text", null)).getMessage();
    }

    private static String expected(String role, String address) {
        return "Invalid " + role + " address '" + address + "': a quoted local part is not supported";
    }
}
