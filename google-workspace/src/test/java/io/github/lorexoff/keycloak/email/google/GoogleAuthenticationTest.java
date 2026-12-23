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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.AccessToken;
import io.github.lorexoff.keycloak.email.core.AccessTokenCache;
import io.github.lorexoff.keycloak.email.core.FakeTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.github.lorexoff.keycloak.email.google.Fixtures.AUDIENCE;
import static io.github.lorexoff.keycloak.email.google.Fixtures.CALLER_TOKEN;
import static io.github.lorexoff.keycloak.email.google.Fixtures.GMAIL_TOKEN;
import static io.github.lorexoff.keycloak.email.google.Fixtures.SENDER;
import static io.github.lorexoff.keycloak.email.google.Fixtures.SERVICE_ACCOUNT;
import static io.github.lorexoff.keycloak.email.google.Fixtures.form;
import static io.github.lorexoff.keycloak.email.google.Fixtures.metadataOptions;
import static io.github.lorexoff.keycloak.email.google.Fixtures.token;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The way to a Gmail access token, for each kind of authentication, with the exact requests it takes. */
class GoogleAuthenticationTest {

    private static final String SIGNED_JWT = "fake.signed.jwt";
    private static final String PLATFORM_TOKEN = "fake.platform.jwt";
    private static final Timeouts TIMEOUTS = new Timeouts(1000, 2000);
    private static final long NOW = 1_798_020_000L;

    private static final String SIGN_JWT = "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/"
            + SERVICE_ACCOUNT + ":signJwt";

    private final FakeTransport metadata = new FakeTransport();
    private final FakeTransport transport = new FakeTransport();
    private final Fixtures.TestClock clock = new Fixtures.TestClock();

    @TempDir
    Path directory;

    @Test
    void signsAsTheServiceAccountWithTheIdentityOfTheMetadataServer() throws Exception {
        metadata.respondWith(200, token(CALLER_TOKEN));
        transport.respondWith(200, signedJwt()).respondWith(200, token(GMAIL_TOKEN));

        assertThat(fetch(metadataOptions()).bearer(), is("Bearer " + GMAIL_TOKEN));

        assertThat(metadata.requestCount(), is(1));
        TransportRequest identity = metadata.request(0);
        assertThat(identity.method(), is("GET"));
        assertThat(identity.uri().toString(),
                is("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"));
        assertThat(identity.headers(), is(Map.of("Metadata-Flavor", "Google")));
        assertThat(identity.connectTimeoutMillis(), is(1000));
        assertThat(identity.readTimeoutMillis(), is(2000));

        assertThat(transport.requestCount(), is(2));
        assertSignatureRequest(transport.request(0));
        assertExchange(transport.request(1), SIGNED_JWT);
    }

    @Test
    void exchangesThePlatformTokenAtTheSecurityTokenService() throws Exception {
        transport.respondWith(200, token(CALLER_TOKEN)).respondWith(200, signedJwt()).respondWith(200, token(GMAIL_TOKEN));

        assertThat(fetch(federationOptions()).bearer(), is("Bearer " + GMAIL_TOKEN));

        assertThat(metadata.requestCount(), is(0));
        assertThat(transport.requestCount(), is(3));
        TransportRequest exchange = transport.request(0);
        assertThat(exchange.method(), is("POST"));
        assertThat(exchange.uri().toString(), is("https://sts.googleapis.com/v1/token"));
        // Google says that an Authorization header can make this request fail.
        assertThat(exchange.headers(), is(Map.of("Accept", "application/json",
                "Content-Type", "application/x-www-form-urlencoded")));
        assertThat(form(exchange), is(Map.of(
                "grant_type", "urn:ietf:params:oauth:grant-type:token-exchange",
                "audience", AUDIENCE,
                "scope", "https://www.googleapis.com/auth/cloud-platform",
                "requested_token_type", "urn:ietf:params:oauth:token-type:access_token",
                "subject_token_type", "urn:ietf:params:oauth:token-type:jwt",
                "subject_token", PLATFORM_TOKEN)));
        assertSignatureRequest(transport.request(1));
        assertExchange(transport.request(2), SIGNED_JWT);
    }

    @Test
    void signsWithTheKeyFileAndIgnoresItsTokenUri() throws Exception {
        TestKey key = new TestKey();
        transport.respondWith(200, token(GMAIL_TOKEN));

        assertThat(fetch(keyFileOptions(key.write(directory.resolve("key.json")))).bearer(), is("Bearer " + GMAIL_TOKEN));

        assertThat(metadata.requestCount(), is(0));
        assertThat(transport.requestCount(), is(1));
        String assertion = form(transport.request(0)).get("assertion");
        assertExchange(transport.request(0), assertion);
        assertThat(TestKey.header(assertion), is(json("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"fake-key-id\"}")));
        assertThat(key.verify(assertion), is(claims(TestKey.CLIENT_EMAIL)));
        assertThat(assertion, not(containsString("=")));
    }

    @Test
    void readsARotatedKeyAndARotatedPlatformTokenAtTheNextRefresh() throws Exception {
        Path file = new TestKey().write(directory.resolve("key.json"));
        AccessTokenCache tokens = tokens(keyFileOptions(file));
        transport.respondWith(200, token("first")).respondWith(200, token("second"));
        AccessToken first = tokens.get(transport, TIMEOUTS);
        assertThat(tokens.get(transport, TIMEOUTS), is(sameInstance(first)));

        TestKey rotated = new TestKey();
        rotated.write(file);
        clock.advance(Duration.ofMinutes(56));
        assertThat(tokens.get(transport, TIMEOUTS).bearer(), is("Bearer second"));
        rotated.verify(form(transport.request(1)).get("assertion"));

        transport.respondWith(400, "{}").respondWith(400, "{}");
        Map<String, String> options = federationOptions();
        assertThrows(EmailException.class, () -> fetch(options));
        Files.writeString(Path.of(options.get("federated-token-file")), "rotated.platform.jwt\n");
        assertThrows(EmailException.class, () -> fetch(options));
        assertThat(form(transport.lastRequest()).get("subject_token"), is("rotated.platform.jwt"));
    }

    @Test
    void declaresHowManyRequestsATokenTakes() throws Exception {
        AssertionSigner keyFile = new KeyFileSigner("/key.json");
        AssertionSigner signJwt = new IamCredentialsSigner(SERVICE_ACCOUNT, CallerTokens.metadata(metadata));

        assertThat(new DelegatedTokenSource(SENDER, keyFile, clock).maxRequests(), is(1));
        assertThat(new DelegatedTokenSource(SENDER, signJwt, clock).maxRequests(), is(3));
    }

    @Test
    void saysThatTheMetadataServerExistsOnlyOnGoogleCloud() {
        metadata.failWith(new IOException("no route"));

        assertThat(failure(metadataOptions()), is("Could not reach Google metadata server at metadata.google.internal:"
                + " no route [it exists only on Google Cloud; elsewhere, set the authentication option to"
                + " workload-identity-federation]"));

        metadata.respondWith(404, "<html>not found</html>");
        assertThat(failure(metadataOptions()),
                is("Google metadata server refused to issue an access token (HTTP 404)"));
        assertThat(transport.requestCount(), is(0));
    }

    @Test
    void reportsARefusedPlatformTokenWithoutQuotingIt() throws Exception {
        transport.respondWith(400, "{\"error\":\"invalid_grant\",\"error_description\":\"The audience in " + PLATFORM_TOKEN
                + " does not match.\"}");

        assertThat(failure(federationOptions()), is("Google Security Token Service refused to issue an access token"
                + " (HTTP 400, invalid_grant): The audience in <redacted> does not match."));
    }

    @Test
    void explainsAMissingRightToSign() {
        metadata.respondWith(200, token(CALLER_TOKEN));
        transport.respondWith(403, "{\"error\":{\"code\":403,\"message\":\"Permission 'iam.serviceAccounts.signJwt' denied"
                + " on " + SERVICE_ACCOUNT + ".\",\"status\":\"PERMISSION_DENIED\"}}");

        assertThat(failure(metadataOptions()), is("Google IAM Credentials API refused to sign (HTTP 403,"
                + " PERMISSION_DENIED): Permission 'iam.serviceAccounts.signJwt' denied on <address redacted>."
                + " [the identity Keycloak runs as needs roles/iam.serviceAccountTokenCreator on the service account, and"
                + " the API must be enabled in its project]"));
        assertThat(transport.requestCount(), is(1));
    }

    @Test
    void reportsTheOtherFailuresOfTheSigningApi() {
        metadata.respondWith(200, token(CALLER_TOKEN)).respondWith(200, token(CALLER_TOKEN));
        transport.respondWith(503, "<html>unavailable</html>").respondWith(200, "{\"keyId\":\"1\"}");

        assertThat(failure(metadataOptions()),
                is("Google IAM Credentials API refused to sign (HTTP 503) [temporary: try again later]"));
        assertThat(failure(metadataOptions()), is("Google IAM Credentials API returned no signed JWT"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "401 | unauthorized_client | under domain-wide delegation in the Workspace Admin console; a change can take up to 24 hours]",
            "403 | access_denied | under domain-wide delegation in the Workspace Admin console; a change can take up to 24 hours]",
            "400 | invalid_grant | [the sender must be an existing user of the Workspace domain, the server's clock must be right, and the service account's key must be active]",
            "400 | invalid_scope | invalid_scope): Reason given.",
            "503 | backend_error | Reason given. [temporary: try again later]"})
    void explainsARefusedAssertion(int status, String error, String ending) throws Exception {
        TestKey key = new TestKey();
        Path file = key.write(directory.resolve("key.json"));
        transport.respondWith(status, "{\"error\":\"" + error + "\",\"error_description\":\"Reason given.\"}");

        String message = failure(keyFileOptions(file));

        assertThat(message, allOf(containsString("Google refused to issue an access token (HTTP " + status + ", " + error
                + "): Reason given."), endsWith(ending)));
        assertThat(message, not(containsString(form(transport.lastRequest()).get("assertion"))));
        assertThat(message, not(containsString(SENDER)));
    }

    @Test
    void doesNotQuoteTheKeyWhenTheFileIsBroken() throws Exception {
        TestKey key = new TestKey();
        String secret = key.privateKeyBase64().substring(0, 40);
        Path file = directory.resolve("key.json");
        String location = "key-file points at " + file + ", which ";

        assertBrokenKeyFile(file, location + "cannot be read", secret);

        Files.writeString(file, key.privateKeyBase64());
        assertBrokenKeyFile(file, location + "is not JSON", secret);

        Files.writeString(file, " ".repeat(KeyFileSigner.MAX_BYTES + 1));
        assertBrokenKeyFile(file, location + "is larger than 65536 bytes, so it is not a key file", secret);

        assertBrokenKeyFile(key, file, "type", "external_account",
                location + "is not a service account key: its type is not service_account");
        assertBrokenKeyFile(key, file, "private_key", "-----BEGIN PRIVATE KEY-----\n" + secret,
                location + "has a private_key that is not an RSA key in PKCS #8 PEM format");
        assertBrokenKeyFile(key, file, "private_key", secret + "!",
                location + "has a private_key that is not an RSA key in PKCS #8 PEM format");
        assertThat(transport.requestCount(), is(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"private_key", "private_key_id", "client_email"})
    void namesTheFieldThatAKeyFileLacks(String field) throws Exception {
        TestKey key = new TestKey();
        Path file = directory.resolve("key.json");

        assertBrokenKeyFile(key, file, field, "", "key-file points at " + file + ", which has no " + field);
    }

    private void assertBrokenKeyFile(TestKey key, Path file, String field, String value, String expected)
            throws Exception {
        Map<String, Object> content = key.content();
        content.put(field, value);
        Files.write(file, JsonSerialization.writeValueAsBytes(content));
        assertBrokenKeyFile(file, expected, key.privateKeyBase64().substring(0, 40));
    }

    /** The causes too: Keycloak logs the whole exception. */
    private void assertBrokenKeyFile(Path file, String expected, String secret) {
        EmailException failure = assertThrows(EmailException.class, () -> fetch(keyFileOptions(file)));
        assertThat(failure.getMessage(), is(expected));
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            assertThat(String.valueOf(cause.getMessage()), not(containsString(secret)));
        }
    }

    private static void assertSignatureRequest(TransportRequest request) throws Exception {
        assertThat(request.method(), is("POST"));
        assertThat(request.uri().toString(), is(SIGN_JWT));
        assertThat(request.headers(), is(Map.of("Authorization", "Bearer " + CALLER_TOKEN,
                "Content-Type", "application/json")));
        JsonNode body = json(request.bodyAsString());
        assertThat(body.size(), is(1));
        assertThat(json(body.get("payload").textValue()), is(claims(SERVICE_ACCOUNT)));
    }

    private static void assertExchange(TransportRequest request, String assertion) {
        assertThat(request.method(), is("POST"));
        assertThat(request.uri().toString(), is("https://oauth2.googleapis.com/token"));
        assertThat(request.headers(), is(Map.of("Accept", "application/json",
                "Content-Type", "application/x-www-form-urlencoded")));
        assertThat(form(request), is(Map.of("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer",
                "assertion", assertion)));
    }

    private static JsonNode claims(String issuer) throws Exception {
        return json("{\"iss\":\"" + issuer + "\",\"sub\":\"" + SENDER + "\","
                + "\"scope\":\"https://www.googleapis.com/auth/gmail.send\","
                + "\"aud\":\"https://oauth2.googleapis.com/token\",\"iat\":" + NOW + ",\"exp\":" + (NOW + 3600) + "}");
    }

    private static JsonNode json(String text) throws Exception {
        return JsonSerialization.mapper.readTree(text);
    }

    private static String signedJwt() {
        return "{\"keyId\":\"1\",\"signedJwt\":\"" + SIGNED_JWT + "\"}";
    }

    private Map<String, String> federationOptions() throws IOException {
        Map<String, String> options = metadataOptions();
        options.putAll(Map.of("authentication", "workload-identity-federation", "federation-audience", AUDIENCE,
                "federated-token-file", Files.writeString(directory.resolve("token"), PLATFORM_TOKEN + "\n").toString()));
        return options;
    }

    private static Map<String, String> keyFileOptions(Path file) {
        return new HashMap<>(Map.of("authentication", "key-file", "key-file", file.toString(),
                "sender", SENDER));
    }

    private AccessTokenCache tokens(Map<String, String> options) {
        return Fixtures.config(options, metadata, clock).accessToken();
    }

    private AccessToken fetch(Map<String, String> options) throws EmailException {
        return tokens(options).get(transport, TIMEOUTS);
    }

    private String failure(Map<String, String> options) {
        return assertThrows(EmailException.class, () -> fetch(options)).getMessage();
    }
}
