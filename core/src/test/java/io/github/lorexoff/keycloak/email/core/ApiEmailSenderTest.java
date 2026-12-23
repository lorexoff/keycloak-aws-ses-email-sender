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

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.keycloak.Config;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailSenderProvider;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A minimal service on the two base classes: what each of the real ones inherits.
 * <p>
 * The selection rules and the configuration errors are covered in depth by the tests of the {@code aws-ses}
 * module, which runs on the same code.
 */
class ApiEmailSenderTest {

    private static final String OPTIONS = "keycloak.emailSender.example.";
    private static final String SELECTED = "keycloak.emailSender.provider";
    private static final String MAX_RETRIES = "keycloak.connectionsHttpClient.default.max-retries";

    private final FakeTransport transport = new FakeTransport();
    private final Map<String, String> realm = new HashMap<>(Map.of("from", "noreply@example.com"));

    @BeforeEach
    void useSystemPropertiesAsTheServerConfiguration() {
        Config.init(new Config.SystemPropertiesConfigProvider());
        System.setProperty(OPTIONS + "api-key", "key-secret");
        System.setProperty(SELECTED, "example");
    }

    @AfterEach
    void clearProperties() {
        for (String property : List.of(OPTIONS + "api-key", OPTIONS + "endpoint", SELECTED, MAX_RETRIES)) {
            System.clearProperty(property);
        }
    }

    @Test
    void logsTheEndpointOfTheSelectedSenderAndNoSecret() {
        assertThat(startupLog(new ExampleFactory(true)),
                contains("INFO Example Mail email sender configured for plan basic (endpoint https://api.example.com)"));
    }

    @Test
    void staysAtDebugLevelWhenAnotherSenderIsInUse() {
        System.setProperty(SELECTED, "default");
        System.setProperty(OPTIONS + "endpoint", "http://localhost:8080");
        System.setProperty(MAX_RETRIES, "3");

        assertThat(startupLog(new ExampleFactory(true)), contains("DEBUG Example Mail email sender is available for plan"
                + " basic but the server uses the 'default' sender"));
    }

    @Test
    void warnsAboutAnEndpointThatIsNotHttps() {
        System.setProperty(OPTIONS + "endpoint", "http://localhost:8080");

        assertThat(startupLog(new ExampleFactory(true)), hasItem("WARN The Example Mail endpoint"
                + " http://localhost:8080 is not HTTPS; email, including action tokens, will be sent in clear text"));
    }

    @Test
    void warnsAboutRetriesUnlessTheServiceRecognisesARepeatedRequest() {
        System.setProperty(MAX_RETRIES, "3");

        assertThat(startupLog(new ExampleFactory(true)), hasItem("WARN spi-connections-http-client--default--max-retries"
                + " is set to 3: a retried Example Mail request can deliver the same email twice, because the Example Mail"
                + " API has no idempotency key"));
        assertThat(startupLog(new ExampleFactory(false)).stream().filter(line -> line.startsWith("WARN")).toList(),
                is(empty()));
    }

    @Test
    void failsTheBootOnlyWhenSelected() {
        System.setProperty(OPTIONS + "api-key", "key-secret\u00e8");

        assertThat(assertThrows(SenderConfigurationException.class, () -> startupLog(new ExampleFactory(true)))
                .getMessage(), not(containsString("key-secret")));

        System.setProperty(SELECTED, "default");
        ExampleFactory factory = new ExampleFactory(true);
        assertThat(startupLog(factory).toString(), not(containsString("key-secret")));
        assertThrows(SenderConfigurationException.class, () -> factory.create(TestSessions.withHttpClient()));
    }

    @Test
    void saysSoWhenItWasNeverInitialised() {
        assertThat(assertThrows(SenderConfigurationException.class, () -> new ExampleFactory(true).create(null))
                .getMessage(), is("The Example Mail email sender was not initialised"));
    }

    @Test
    void createsTheSenderAndNeverOutranksTheDefaultOne() {
        ExampleFactory factory = new ExampleFactory(true);
        startupLog(factory);

        assertThat(factory.create(TestSessions.withHttpClient()), is(instanceOf(ExampleSender.class)));
        assertThat(factory.getId(), is("example"));
        assertThat(factory.order(), is(0));
    }

    @Test
    void deliversOnceWithTheRealmTimeoutsAndLogsNoRecipient() throws Exception {
        transport.respondWith(202, "");
        realm.put("connectionTimeout", "1500");
        realm.put("timeout", "not a number");

        try (CapturedLog log = new CapturedLog(ExampleSender.class)) {
            sender().send(realm, "user@example.com", "Subject", "text", null);

            assertThat(log.lines(), contains("DEBUG Example Mail accepted an email for delivery (requestId=42)"));
        }
        assertThat(transport.requestCount(), is(1));
        assertThat(transport.lastRequest().connectTimeoutMillis(), is(1500));
        assertThat(transport.lastRequest().readTimeoutMillis(), is(2000));
    }

    @Test
    void validatesTheRealmAddressesWithoutTheNetwork() throws Exception {
        sender().validate(realm);

        realm.put("replyTo", "not an address");
        assertThat(assertThrows(EmailException.class, () -> sender().validate(realm)).getMessage(),
                containsString("Invalid reply-to address"));

        realm.put("from", "noreply@straße.de");
        assertThat(assertThrows(EmailException.class, () -> sender().validate(realm)).getMessage(),
                containsString("The Example Mail email sender does not support internationalised"));
        assertThat(transport.requestCount(), is(0));
    }

    private ExampleSender sender() {
        return new ExampleSender(new ExampleConfig(new Secret("key-secret"), URI.create("https://api.example.com"),
                new Timeouts(1000, 2000)), transport);
    }

    private static List<String> startupLog(ExampleFactory factory) {
        try (CapturedLog log = new CapturedLog(ExampleFactory.class)) {
            factory.init(Config.scope("emailSender", "example"));
            factory.postInit(null);
            return log.lines();
        }
    }

    private record ExampleConfig(Secret apiKey, URI endpoint, Timeouts timeouts) implements SenderConfig {

        @Override
        public String description() {
            return "plan basic";
        }
    }

    private static final class ExampleFactory extends ApiEmailSenderProviderFactory<ExampleConfig> {

        private final boolean canDuplicate;

        private ExampleFactory(boolean canDuplicate) {
            super("example", "Example Mail");
            this.canDuplicate = canDuplicate;
        }

        @Override
        protected ExampleConfig configure(SenderOptions options) {
            return new ExampleConfig(options.requiredSecret("api-key"), options.url("endpoint", "https://api.example.com"),
                    options.timeouts());
        }

        @Override
        protected EmailSenderProvider createSender(ExampleConfig config, HttpTransport transport) {
            return new ExampleSender(config, transport);
        }

        @Override
        protected String duplicateReason() {
            return canDuplicate ? super.duplicateReason() : null;
        }
    }

    private static final class ExampleSender extends ApiEmailSenderProvider {

        private final ExampleConfig config;

        private ExampleSender(ExampleConfig config, HttpTransport transport) {
            super("Example Mail", transport, config.timeouts());
            this.config = config;
        }

        @Override
        protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                                 Map<String, String> realmConfig) throws EmailException {
            transport.send("Example Mail", TransportRequest.postJson(config.endpoint(),
                    Map.of("Authorization", "Bearer " + config.apiKey().value()),
                    Map.of("to", message.recipient()), timeouts));
            return "requestId=42";
        }
    }
}
