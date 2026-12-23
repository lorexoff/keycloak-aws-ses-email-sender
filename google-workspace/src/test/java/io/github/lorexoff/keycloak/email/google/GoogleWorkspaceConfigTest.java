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

package io.github.lorexoff.keycloak.email.google;

import java.net.URI;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import io.github.lorexoff.keycloak.email.core.CapturedLog;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.TestSessions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.Config;
import org.keycloak.email.EmailSenderProviderFactory;
import org.keycloak.provider.ProviderConfigProperty;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.github.lorexoff.keycloak.email.google.Fixtures.AUDIENCE;
import static io.github.lorexoff.keycloak.email.google.Fixtures.SENDER;
import static io.github.lorexoff.keycloak.email.google.Fixtures.SERVICE_ACCOUNT;
import static io.github.lorexoff.keycloak.email.google.Fixtures.metadataOptions;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GoogleWorkspaceConfigTest {

    @Test
    void needsOnlyTheServiceAccountAndTheSenderOnGoogleCloud() {
        GoogleWorkspaceConfig config = config(metadataOptions());

        assertThat(config.authentication(), is("metadata"));
        assertThat(config.endpoint(), is(URI.create("https://gmail.googleapis.com/gmail/v1/users/me/messages/send")));
        assertThat(config.timeouts(), is(new Timeouts(10_000, 10_000)));
        assertThat(config.description(), is("authentication metadata"));
    }

    @Test
    void readsTheOtherOptions() {
        Map<String, String> options = metadataOptions();
        options.put("endpoint", "http://localhost:8080/stub/");
        options.put("connect-timeout", "1000");
        options.put("read-timeout", "2000");

        GoogleWorkspaceConfig config = config(options);

        assertThat(config.endpoint(), is(URI.create("http://localhost:8080/stub/gmail/v1/users/me/messages/send")));
        assertThat(config.timeouts(), is(new Timeouts(1000, 2000)));
    }

    @Test
    void refusesAnUnknownAuthentication() {
        Map<String, String> options = metadataOptions();
        options.put("authentication", "password");

        assertThat(refusal(options), is("spi-email-sender--google-workspace--authentication must be one of metadata,"
                + " workload-identity-federation, key-file, but is 'password'"));
    }

    @Test
    void requiresTheServiceAccountUnlessTheKeyFileNamesIt() {
        assertThat(refusal(Map.of()), containsString("No service-account configured"));
        assertThat(refusal(Map.of("authentication", "workload-identity-federation", "federation-audience", AUDIENCE,
                "federated-token-file", "/token")), containsString("No service-account configured"));

        config(Map.of("authentication", "key-file", "key-file", "/key.json", "sender", SENDER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"keycloak", "keycloak@example.com", "keycloak@gserviceaccount.com.attacker.example",
            "keycloak@p.iam.gserviceaccount.com/../other", "a/b@p.iam.gserviceaccount.com",
            "keycloak@p.iam.gserviceaccount.com?x=1", " keycloak@p.iam.gserviceaccount.com"})
    void refusesWhatIsNotAServiceAccountAddress(String value) {
        assertThat(refusal(Map.of("service-account", value)), containsString("The service-account option must be the"
                + " email address of a service account"));
    }

    @ParameterizedTest
    @ValueSource(strings = {SERVICE_ACCOUNT, "123456789-compute@developer.gserviceaccount.com",
            "fake-project@appspot.gserviceaccount.com", "keycloak@project.example.com.iam.gserviceaccount.com"})
    void acceptsEveryFormOfServiceAccountAddress(String value) {
        config(Map.of("service-account", value, "sender", SENDER));
    }

    @Test
    void requiresTheTokenFileAndTheProviderForFederation() {
        Map<String, String> options = metadataOptions();
        options.put("authentication", "workload-identity-federation");
        assertThat(refusal(options), containsString("No federated-token-file configured"));

        options.put("federated-token-file", "/token");
        assertThat(refusal(options), containsString("No federation-audience configured"));

        options.put("federation-audience", AUDIENCE);
        assertThat(config(options).description(), is("authentication workload-identity-federation"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://iam.googleapis.com/projects/1/locations/global/workloadIdentityPools/p/providers/q",
            "//iam.googleapis.com/projects/my-project/locations/global/workloadIdentityPools/p/providers/q",
            "//iam.googleapis.com/projects/1/locations/global/workloadIdentityPools/p",
            "//attacker.example/projects/1/locations/global/workloadIdentityPools/p/providers/q"})
    void refusesAnAudienceThatIsNotAPoolProvider(String value) {
        Map<String, String> options = metadataOptions();
        options.putAll(Map.of("authentication", "workload-identity-federation", "federated-token-file", "/token",
                "federation-audience", value));

        assertThat(refusal(options), allOf(containsString("The federation-audience option must be the full resource"
                + " name of a workload identity pool provider"), containsString("'" + value + "'")));
    }

    @Test
    void readsTheKeyFileVariableOnlyInKeyFileMode() {
        Map<String, String> environment = Map.of("GOOGLE_APPLICATION_CREDENTIALS", "/key.json");

        assertThat(config(Map.of("authentication", "key-file", "sender", SENDER), environment).description(),
                is("authentication key-file"));
        assertThat(assertThrows(SenderConfigurationException.class, () -> config(Map.of(), environment)).getMessage(),
                containsString("No service-account configured"));
        assertThat(refusal(Map.of("authentication", "key-file")), containsString("No key-file configured for the Google"
                + " Workspace email sender. Set --spi-email-sender--google-workspace--key-file, or"
                + " GOOGLE_APPLICATION_CREDENTIALS in the server environment"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"metadata", "workload-identity-federation", "key-file"})
    void requiresTheSenderHoweverTheServerAuthenticates(String authentication) {
        Map<String, String> options = new HashMap<>(Map.of("authentication", authentication,
                "service-account", SERVICE_ACCOUNT, "federated-token-file", "/token", "federation-audience", AUDIENCE,
                "key-file", "/key.json"));
        String missing = "No sender configured for the Google Workspace email sender. Set"
                + " --spi-email-sender--google-workspace--sender";
        assertThat(refusal(options), is(missing));

        options.put("sender", " ");
        assertThat(refusal(options), is(missing));

        options.put("sender", SENDER);
        config(options);
    }

    @Test
    void refusesASenderThatCannotBeUsed() {
        Map<String, String> options = metadataOptions();
        options.put("sender", "mailer@straße.de");

        assertThat(refusal(options), containsString("The sender option cannot be used: The Google Workspace email sender"
                + " does not support internationalised"));
    }

    @Test
    void isRegisteredWithKeycloakAndDescribesEveryOption() {
        EmailSenderProviderFactory factory = ServiceLoader.load(EmailSenderProviderFactory.class).stream()
                .map(ServiceLoader.Provider::get).filter(GoogleWorkspaceEmailSenderProviderFactory.class::isInstance)
                .findFirst().orElseThrow();

        assertThat(factory.getId(), is("google-workspace"));
        assertThat(((GoogleWorkspaceEmailSenderProviderFactory) factory).getConfigMetadata().stream()
                .map(ProviderConfigProperty::getName).toList(), contains("authentication", "service-account", "sender",
                "federated-token-file", "federation-audience", "key-file", "endpoint", "connect-timeout", "read-timeout"));
    }

    @Test
    void stopsTheBootWithoutASenderWhenSelected() {
        Map<String, String> properties = Map.of("keycloak.emailSender.provider", "google-workspace",
                "keycloak.emailSender.google-workspace.service-account", SERVICE_ACCOUNT);
        Config.init(new Config.SystemPropertiesConfigProvider());
        properties.forEach(System::setProperty);
        try {
            assertThat(assertThrows(SenderConfigurationException.class, () -> new GoogleWorkspaceEmailSenderProviderFactory()
                    .init(Config.scope("emailSender", "google-workspace"))).getMessage(),
                    containsString("No sender configured"));
        } finally {
            properties.keySet().forEach(System::clearProperty);
        }
    }

    @Test
    void startsWithTheSelectedSender() {
        String options = "keycloak.emailSender.google-workspace.";
        Map<String, String> properties = Map.of("keycloak.emailSender.provider", "google-workspace",
                options + "service-account", SERVICE_ACCOUNT, options + "sender", SENDER);
        Config.init(new Config.SystemPropertiesConfigProvider());
        properties.forEach(System::setProperty);
        GoogleWorkspaceEmailSenderProviderFactory factory = new GoogleWorkspaceEmailSenderProviderFactory();
        try (CapturedLog log = new CapturedLog(GoogleWorkspaceEmailSenderProviderFactory.class)) {
            factory.init(Config.scope("emailSender", "google-workspace"));
            factory.postInit(null);

            assertThat(log.lines(), is(List.of("INFO Google Workspace email sender configured for authentication metadata"
                    + " (endpoint https://gmail.googleapis.com/gmail/v1/users/me/messages/send)")));
            assertThat(factory.create(TestSessions.withHttpClient()),
                    is(instanceOf(GoogleWorkspaceEmailSenderProvider.class)));
        } finally {
            properties.keySet().forEach(System::clearProperty);
        }
    }

    private static GoogleWorkspaceConfig config(Map<String, String> options) {
        return config(options, Map.of());
    }

    private static GoogleWorkspaceConfig config(Map<String, String> options, Map<String, String> environment) {
        return Fixtures.config(new HashMap<>(options), environment, new FakeTransport(), Clock.systemUTC());
    }

    private static String refusal(Map<String, String> options) {
        return assertThrows(SenderConfigurationException.class, () -> config(options)).getMessage();
    }
}
