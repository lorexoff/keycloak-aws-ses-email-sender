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

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The options, and the token request they lead to: what an option is for shows in what is sent. */
class Microsoft365ConfigTest {

    private static final String TENANT = "11111111-2222-3333-4444-555555555555";
    private static final String CLIENT = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String FAKE_SECRET = "fake~client+secret&1";
    private static final String TOKEN_ANSWER =
            "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"fake.graph.token\"}";

    @TempDir
    Path directory;

    private final Map<String, String> options = new HashMap<>(Map.of("sender", "keycloak@example.com"));
    private final Map<String, String> environment = new HashMap<>();
    private final FakeTransport transport = new FakeTransport();
    private final MovableClock clock = new MovableClock();

    @Test
    void requestsATokenWithTheClientSecret() throws Exception {
        withSecret();
        transport.respondWith(200, TOKEN_ANSWER);

        assertThat(token(config()).bearer(), is("Bearer fake.graph.token"));

        TransportRequest request = transport.lastRequest();
        assertThat(request.method(), is("POST"));
        assertThat(request.uri(), is(URI.create("https://login.microsoftonline.com/" + TENANT + "/oauth2/v2.0/token")));
        assertThat(request.headers(), is(Map.of("Accept", "application/json",
                "Content-Type", "application/x-www-form-urlencoded")));
        assertThat(form(request), is(Map.of(
                "grant_type", "client_credentials",
                "client_id", CLIENT,
                "scope", "https://graph.microsoft.com/.default",
                "client_secret", FAKE_SECRET)));
    }

    @Test
    void requestsATokenWithTheFederatedTokenAndReadsTheFileAtEachRefresh() throws Exception {
        Path file = Files.writeString(directory.resolve("token"), "first.fake.jwt\n");
        identity(options, "tenant-id", "client-id");
        options.put("federated-token-file", file.toString());
        transport.respondWith(200, TOKEN_ANSWER).respondWith(200, TOKEN_ANSWER);
        Microsoft365Config config = config();

        token(config);
        assertThat(form(transport.lastRequest()), is(Map.of(
                "grant_type", "client_credentials",
                "client_id", CLIENT,
                "scope", "https://graph.microsoft.com/.default",
                "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer",
                "client_assertion", "first.fake.jwt")));

        Files.writeString(file, "rotated.fake.jwt\n");
        token(config);
        assertThat("the token is kept between sends", transport.requestCount(), is(1));

        clock.advance(Duration.ofHours(1));
        token(config);
        assertThat(transport.requestCount(), is(2));
        assertThat(form(transport.lastRequest()).get("client_assertion"), is("rotated.fake.jwt"));
    }

    @Test
    void readsTheVariablesThatTheWorkloadIdentityWebhookInjects() throws Exception {
        Path file = Files.writeString(directory.resolve("token"), "injected.fake.jwt");
        identity(environment, "AZURE_TENANT_ID", "AZURE_CLIENT_ID");
        environment.put("AZURE_FEDERATED_TOKEN_FILE", file.toString());
        environment.put("AZURE_AUTHORITY_HOST", "https://login.microsoftonline.us/");
        environment.put("AZURE_CLIENT_SECRET", FAKE_SECRET);
        transport.respondWith(200, TOKEN_ANSWER);

        Microsoft365Config config = config();
        token(config);

        assertThat(config.description(), is("cloud global with workload identity federation"));
        assertThat(transport.lastRequest().uri(),
                is(URI.create("https://login.microsoftonline.us/" + TENANT + "/oauth2/v2.0/token")));
        assertThat(form(transport.lastRequest()).get("client_id"), is(CLIENT));
        assertThat("federation wins over a secret when both come from the environment",
                form(transport.lastRequest()).get("client_assertion"), is("injected.fake.jwt"));
    }

    @Test
    void readsTheClientSecretFromTheEnvironment() throws Exception {
        identity(environment, "AZURE_TENANT_ID", "AZURE_CLIENT_ID");
        environment.put("AZURE_CLIENT_SECRET", FAKE_SECRET);
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(form(transport.lastRequest()).get("client_secret"), is(FAKE_SECRET));
    }

    @Test
    void prefersEveryOptionToItsVariable() throws Exception {
        withSecret();
        options.put("authority-host", "https://login.example.com");
        environment.put("AZURE_TENANT_ID", "other.example.com");
        environment.put("AZURE_CLIENT_ID", "99999999-9999-9999-9999-999999999999");
        environment.put("AZURE_AUTHORITY_HOST", "https://other.example.com");
        environment.put("AZURE_CLIENT_SECRET", "fake-other-secret");
        environment.put("AZURE_FEDERATED_TOKEN_FILE", "/nonexistent");
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(transport.lastRequest().uri(),
                is(URI.create("https://login.example.com/" + TENANT + "/oauth2/v2.0/token")));
        assertThat(form(transport.lastRequest()).get("client_id"), is(CLIENT));
        assertThat(form(transport.lastRequest()).get("client_secret"), is(FAKE_SECRET));
    }

    @ParameterizedTest
    @CsvSource({
            ", , https://login.microsoftonline.com",
            ", https://login.example.com, https://login.example.com",
            "us-gov, https://login.example.com, https://login.microsoftonline.us",
            "global, https://login.example.com, https://login.microsoftonline.com"})
    void prefersTheAuthorityOfAnExplicitCloudToTheVariable(String cloud, String variable, String authority)
            throws Exception {
        withSecret();
        options.put("cloud", cloud);
        environment.put("AZURE_AUTHORITY_HOST", variable);
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(transport.lastRequest().uri(), is(URI.create(authority + "/" + TENANT + "/oauth2/v2.0/token")));
    }

    @Test
    void prefersAnExplicitAuthorityToTheCloud() throws Exception {
        withSecret();
        options.put("cloud", "china");
        options.put("authority-host", "https://login.chinacloudapi.cn");
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(transport.lastRequest().uri(),
                is(URI.create("https://login.chinacloudapi.cn/" + TENANT + "/oauth2/v2.0/token")));
        assertThat(form(transport.lastRequest()).get("scope"), is("https://microsoftgraph.chinacloudapi.cn/.default"));
    }

    @Test
    void prefersAnExplicitTokenFileToASecretFromTheEnvironment() {
        identity(options, "tenant-id", "client-id");
        options.put("federated-token-file", "/var/run/token");
        environment.put("AZURE_CLIENT_SECRET", FAKE_SECRET);

        assertThat(config().description(), is("cloud global with workload identity federation"));
    }

    @Test
    void refusesTwoExplicitCredentials() {
        withSecret();
        options.put("federated-token-file", "/var/run/token");

        assertThat(refusal(), is("Both --spi-email-sender--microsoft-365--federated-token-file and"
                + " --spi-email-sender--microsoft-365--client-secret are set. The Microsoft 365 email sender"
                + " authenticates in one way: remove one of them"));
    }

    @Test
    void refusesToStartWithoutACredential() {
        identity(options, "tenant-id", "client-id");

        assertThat(refusal(), is("No credential configured for the Microsoft 365 email sender. Set"
                + " --spi-email-sender--microsoft-365--federated-token-file or AZURE_FEDERATED_TOKEN_FILE for workload"
                + " identity federation, or --spi-email-sender--microsoft-365--client-secret or AZURE_CLIENT_SECRET"
                + " for a client secret"));
    }

    @ParameterizedTest
    @CsvSource({
            "global, https://login.microsoftonline.com, https://graph.microsoft.com",
            "us-gov, https://login.microsoftonline.us, https://graph.microsoft.us",
            "us-dod, https://login.microsoftonline.us, https://dod-graph.microsoft.us",
            "china, https://login.partner.microsoftonline.cn, https://microsoftgraph.chinacloudapi.cn"})
    void usesTheHostsOfTheCloud(String cloud, String authority, String graph) throws Exception {
        withSecret();
        options.put("cloud", cloud);
        transport.respondWith(200, TOKEN_ANSWER);

        Microsoft365Config config = config();
        token(config);

        assertThat(config.endpoint(), is(URI.create(graph)));
        assertThat(config.description(), is("cloud " + cloud + " with a client secret"));
        assertThat(transport.lastRequest().uri(), is(URI.create(authority + "/" + TENANT + "/oauth2/v2.0/token")));
        assertThat(form(transport.lastRequest()).get("scope"), is(graph + "/.default"));
    }

    @Test
    void keepsTheScopeOfTheCloudWhenTheEndpointIsOverridden() throws Exception {
        withSecret();
        options.put("cloud", "us-gov");
        options.put("endpoint", "https://proxy.example.com/graph/");
        transport.respondWith(200, TOKEN_ANSWER);

        Microsoft365Config config = config();
        token(config);

        assertThat(config.endpoint(), is(URI.create("https://proxy.example.com/graph")));
        assertThat(form(transport.lastRequest()).get("scope"), is("https://graph.microsoft.us/.default"));
    }

    @Test
    void sendsFromTheConfiguredMailbox() {
        withSecret();
        assertThat(config().sendMailUri().toString(),
                is("https://graph.microsoft.com/v1.0/users/keycloak%40example.com/sendMail"));

        options.put("sender", "keycloak+login@example.com");
        assertThat(config().sendMailUri().toString(),
                is("https://graph.microsoft.com/v1.0/users/keycloak%2Blogin%40example.com/sendMail"));

        options.put("sender", "a/b?c#d@example.com");
        assertThat("a slash cannot leave the segment", config().sendMailUri().toString(),
                is("https://graph.microsoft.com/v1.0/users/a%2Fb%3Fc%23d%40example.com/sendMail"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = " ")
    void refusesToStartWithoutASender(String sender) {
        withSecret();
        options.put("sender", sender);

        assertThat(refusal(), is("No sender configured for the Microsoft 365 email sender. Set"
                + " --spi-email-sender--microsoft-365--sender"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"common", "organizations", "consumers", "..", "contoso.com/../other", "contoso.com?x",
            "https://contoso.com", "11111111-2222-3333-4444-55555555555", "contoso.com\n"})
    void refusesATenantThatIsNeitherAGuidNorADomain(String tenant) {
        withSecret();
        options.put("tenant-id", tenant);

        assertThat(refusal(), is("The tenant-id of the Microsoft 365 email sender must be the directory (tenant) ID,"
                + " a GUID, or a domain of the tenant such as contoso.onmicrosoft.com"));
    }

    @Test
    void acceptsADomainAsTheTenant() throws Exception {
        withSecret();
        options.put("tenant-id", "contoso.onmicrosoft.com");
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(transport.lastRequest().uri(),
                is(URI.create("https://login.microsoftonline.com/contoso.onmicrosoft.com/oauth2/v2.0/token")));
    }

    @Test
    void refusesAClientIdThatIsNotAGuidWithoutQuotingIt() {
        withSecret();
        options.put("client-id", FAKE_SECRET);

        assertThat(refusal(), is("The client-id of the Microsoft 365 email sender must be the application (client) ID"
                + " of the app registration, a GUID"));
    }

    @Test
    void namesTheSettingsThatAreMissing() {
        options.put("client-secret", FAKE_SECRET);
        assertThat(refusal(), is("No tenant-id configured for the Microsoft 365 email sender. Set"
                + " --spi-email-sender--microsoft-365--tenant-id, or AZURE_TENANT_ID in the server environment"));

        options.put("tenant-id", TENANT);
        assertThat(refusal(), is("No client-id configured for the Microsoft 365 email sender. Set"
                + " --spi-email-sender--microsoft-365--client-id, or AZURE_CLIENT_ID in the server environment"));
    }

    @ParameterizedTest
    @CsvSource({
            "cloud, germany, 'must be one of global, us-gov, us-dod, china, but is'",
            "authority-host, login.microsoftonline.com, must be absolute",
            "endpoint, ftp://graph.example.com, must be http or https",
            "sender, not an address, 'spi-email-sender--microsoft-365--sender cannot be used: Invalid sender address'",
            "sender, noreply@straße.de, does not support internationalised",
            "client-secret, fake-sécret, contains a character that is not printable ASCII",
            "read-timeout, 10s, must be a whole number of milliseconds"})
    void refusesAValueThatCannotBeUsed(String option, String value, String reason) {
        withSecret();
        options.put(option, value);

        assertThat(refusal(), containsString(reason));
        assertThat(refusal(), not(containsString("fake-s")));
    }

    @Test
    void usesTheConfiguredTimeouts() {
        withSecret();
        options.put("connect-timeout", "1500");
        options.put("read-timeout", "2500");

        assertThat(config().timeouts(), is(new Timeouts(1500, 2500)));
    }

    @Test
    void explainsWhyMicrosoftEntraIdRefusedTheApplication() {
        withSecret();
        // The error format of the client credentials page, with the description of AADSTS7000215.
        transport.respondWith(401, "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: Invalid client"
                + " secret provided.\\r\\nTrace ID: 0000aaaa-11bb-cccc-dd22-eeeeee333333\\r\\nCorrelation ID:"
                + " aaaa0000-bb11-2222-33cc-444444dddddd\\r\\nTimestamp: 2026-01-09 02:02:12Z\","
                + "\"error_codes\":[7000215],\"trace_id\":\"0000aaaa-11bb-cccc-dd22-eeeeee333333\"}");

        assertThat(assertThrows(EmailException.class, () -> token(config())).getMessage(),
                is("Microsoft Entra ID refused to issue an access token (HTTP 401, invalid_client): AADSTS7000215:"
                        + " Invalid client secret provided. [trace id: 0000aaaa-11bb-cccc-dd22-eeeeee333333]"));
    }

    @Test
    void namesTheVariableOfATokenFileThatCannotBeRead() {
        identity(options, "tenant-id", "client-id");
        String missing = directory.resolve("missing").toString();
        environment.put("AZURE_FEDERATED_TOKEN_FILE", missing);
        assertThat(assertThrows(EmailException.class, () -> token(config())).getMessage(),
                is("AZURE_FEDERATED_TOKEN_FILE points at " + missing + ", which cannot be read"));

        options.put("federated-token-file", missing);
        assertThat(assertThrows(EmailException.class, () -> token(config())).getMessage(),
                is("spi-email-sender--microsoft-365--federated-token-file points at " + missing
                        + ", which cannot be read"));
        assertThat(transport.requestCount(), is(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://login.example.com", "http://localhost.example.com", "http://127.0.0.1.example.com",
            "http://10.0.0.1:8080"})
    void refusesToSendTheCredentialInClearText(String authority) {
        withSecret();
        options.put("authority-host", authority);
        String expected = "The Microsoft 365 authority-host must be HTTPS, because the application's credential is sent"
                + " to it, but is '" + authority + "'. Only a loopback address may use HTTP";
        assertThat(refusal(), is(expected));

        options.remove("authority-host");
        environment.put("AZURE_AUTHORITY_HOST", authority);
        assertThat(refusal(), is(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080", "http://127.0.0.1:8080/stub", "http://127.1.2.3", "http://[::1]:8080"})
    void allowsHttpOnALoopbackAddress(String authority) throws Exception {
        withSecret();
        options.put("authority-host", authority);
        transport.respondWith(200, TOKEN_ANSWER);

        token(config());

        assertThat(transport.lastRequest().uri(), is(URI.create(authority + "/" + TENANT + "/oauth2/v2.0/token")));
    }

    @Test
    void printsNoSecret() {
        withSecret();
        SenderOptions senderOptions = senderOptions();

        assertThat(config().toString(), not(containsString(FAKE_SECRET)));
        assertThat(new EntraTokenSource(URI.create("https://login.example.com"), CLIENT, "scope",
                ClientCredential.from(senderOptions)).toString(), not(containsString(FAKE_SECRET)));
    }

    private void withSecret() {
        identity(options, "tenant-id", "client-id");
        options.put("client-secret", FAKE_SECRET);
    }

    private static void identity(Map<String, String> settings, String tenantKey, String clientKey) {
        settings.put(tenantKey, TENANT);
        settings.put(clientKey, CLIENT);
    }

    private SenderOptions senderOptions() {
        return new SenderOptions(Microsoft365Config.PROVIDER_ID, Microsoft365Config.SERVICE_NAME, options::get,
                environment::get);
    }

    private Microsoft365Config config() {
        return Microsoft365Config.from(senderOptions(), clock);
    }

    private AccessToken token(Microsoft365Config config) throws EmailException {
        return config.tokens().get(transport, config.timeouts());
    }

    private String refusal() {
        return assertThrows(SenderConfigurationException.class, this::config).getMessage();
    }

    private static Map<String, String> form(TransportRequest request) {
        Map<String, String> form = new TreeMap<>();
        for (String field : List.of(request.bodyAsString().split("&"))) {
            String[] pair = field.split("=", 2);
            form.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
        }
        return form;
    }

    private static final class MovableClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
