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

package io.github.lorexoff.keycloak.email.microsoft;

import java.util.List;
import java.util.ServiceLoader;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.TestSessions;

import org.keycloak.Config;
import org.keycloak.email.EmailSenderProviderFactory;
import org.keycloak.provider.ProviderConfigProperty;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** What the factory adds to the shared one, whose rules on selection and failures core tests. */
class Microsoft365EmailSenderProviderFactoryTest {

    private static final String OPTIONS = "keycloak.emailSender.microsoft-365.";
    private static final String SELECTED = "keycloak.emailSender.provider";
    private static final String MAX_RETRIES = "keycloak.connectionsHttpClient.default.max-retries";

    private final Microsoft365EmailSenderProviderFactory factory = new Microsoft365EmailSenderProviderFactory();

    @BeforeEach
    void useSystemPropertiesAsTheServerConfiguration() {
        Config.init(new Config.SystemPropertiesConfigProvider());
        System.setProperty(SELECTED, "microsoft-365");
        System.setProperty(OPTIONS + "tenant-id", "contoso.onmicrosoft.com");
        System.setProperty(OPTIONS + "client-id", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        System.setProperty(OPTIONS + "client-secret", "fake-client-secret");
        System.setProperty(OPTIONS + "cloud", "global");
        System.setProperty(OPTIONS + "sender", "keycloak@example.com");
    }

    @AfterEach
    void clearProperties() {
        for (String option : List.of("tenant-id", "client-id", "client-secret", "cloud", "sender")) {
            System.clearProperty(OPTIONS + option);
        }
        System.clearProperty(SELECTED);
        System.clearProperty(MAX_RETRIES);
    }

    @Test
    void isRegistered() {
        assertThat(ServiceLoader.load(EmailSenderProviderFactory.class).stream().map(ServiceLoader.Provider::type)
                .filter(type -> type == Microsoft365EmailSenderProviderFactory.class).count(), is(1L));
        assertThat(factory.getId(), is("microsoft-365"));
    }

    @Test
    void logsTheConfigurationWithoutTheSecretAndCreatesTheSender() {
        System.setProperty(MAX_RETRIES, "2");

        try (CapturedLog log = new CapturedLog(Microsoft365EmailSenderProviderFactory.class)) {
            factory.init(Config.scope("emailSender", "microsoft-365"));
            factory.postInit(null);

            assertThat(log.lines(), contains(
                    "INFO Microsoft 365 email sender configured for cloud global with a client secret (endpoint"
                            + " https://graph.microsoft.com)",
                    "WARN spi-connections-http-client--default--max-retries is set to 2: a retried Microsoft 365 request"
                            + " can deliver the same email twice, because Microsoft Graph documents no idempotency key"
                            + " for sendMail"));
        }
        assertThat(factory.create(TestSessions.withHttpClient()), is(instanceOf(Microsoft365EmailSenderProvider.class)));
    }

    @Test
    void stopsTheBootWhenSelectedWithoutASender() {
        System.clearProperty(OPTIONS + "sender");

        assertThrows(SenderConfigurationException.class,
                () -> factory.init(Config.scope("emailSender", "microsoft-365")));
    }

    @Test
    void describesEveryOptionAndMarksTheSecret() {
        List<ProviderConfigProperty> metadata = factory.getConfigMetadata();

        assertThat(metadata.stream().map(ProviderConfigProperty::getName).toList(), contains("tenant-id", "client-id",
                "federated-token-file", "client-secret", "sender", "cloud", "endpoint", "authority-host",
                "connect-timeout", "read-timeout"));
        assertThat(metadata.stream().filter(ProviderConfigProperty::isSecret).map(ProviderConfigProperty::getName)
                .toList(), contains("client-secret"));
        metadata.forEach(option -> assertThat(option.getName(), option.getHelpText(), is(not(blankOrNullString()))));
    }
}
