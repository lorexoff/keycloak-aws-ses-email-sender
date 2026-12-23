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

package io.github.lorexoff.keycloak.email.resend;

import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TestSessions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.Config;
import org.keycloak.provider.ProviderConfigProperty;

import java.net.URI;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ResendEmailSenderProviderFactoryTest {

    private static final String API_KEY_PROPERTY = "keycloak.emailSender.resend.api-key";

    @BeforeEach
    void useSystemPropertiesAsTheServerConfiguration() {
        Config.init(new Config.SystemPropertiesConfigProvider());
    }

    @AfterEach
    void clearProperties() {
        System.clearProperty(API_KEY_PROPERTY);
    }

    @Test
    void readsTheApiKeyFromTheEnvironment() {
        ResendConfig config = config(Map.of(), Map.of("RESEND_API_KEY", "re_from_environment\n"));

        assertThat(config.apiKey().value(), is("re_from_environment"));
        assertThat(config.endpoint(), is(URI.create("https://api.resend.com")));
        assertThat(config.toString(), not(containsString("re_from_environment")));
    }

    @Test
    void prefersTheOptionsOverTheDefaults() {
        ResendConfig config = config(Map.of("api-key", "re_from_option", "endpoint", "https://stub.example.com/api/",
                "connect-timeout", "100", "read-timeout", "200"), Map.of("RESEND_API_KEY", "re_from_environment"));

        assertThat(config.apiKey().value(), is("re_from_option"));
        assertThat(config.endpoint(), is(URI.create("https://stub.example.com/api")));
        assertThat(config.timeouts().connectMillis(), is(100));
        assertThat(config.timeouts().readMillis(), is(200));
    }

    @Test
    void namesWhatIsMissingOrUnusableWithoutQuotingTheKey() {
        assertThat(assertThrows(SenderConfigurationException.class, () -> config(Map.of(), Map.of())).getMessage(),
                is("No api-key configured for the Resend email sender. Set --spi-email-sender--resend--api-key,"
                        + " or RESEND_API_KEY in the server environment"));
        assertThat(assertThrows(SenderConfigurationException.class,
                        () -> config(Map.of(), Map.of("RESEND_API_KEY", "re_a\nb"))).getMessage(),
                is("RESEND_API_KEY contains a character that is not printable ASCII"));
    }

    @Test
    void createsTheSenderAndDeclaresTheKeySecret() {
        System.setProperty(API_KEY_PROPERTY, "re_test_not_a_real_key");
        ResendEmailSenderProviderFactory factory = new ResendEmailSenderProviderFactory();
        factory.init(Config.scope("emailSender", "resend"));

        assertThat(factory.create(TestSessions.withHttpClient()), is(instanceOf(ResendEmailSenderProvider.class)));
        assertThat(factory.getId(), is("resend"));
        assertThat(factory.duplicateReason(), is((String) null));
        assertThat(factory.getConfigMetadata().stream().filter(ProviderConfigProperty::isSecret)
                .map(ProviderConfigProperty::getName).toList(), contains("api-key"));
    }

    private static ResendConfig config(Map<String, String> options, Map<String, String> environment) {
        return ResendConfig.from(new SenderOptions("resend", "Resend", options::get, environment::get));
    }
}
