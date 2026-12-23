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

import org.keycloak.Config;
import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.email.EmailSenderProvider;
import org.keycloak.email.EmailSenderProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

import org.jboss.logging.Logger;

/**
 * The life of an email sender on a server: read the options once, stop the boot when they are broken
 * and this is the sender in use, and stay out of the way otherwise.
 * <p>
 * Selecting a sender is an explicit act: {@code --spi-email-sender--provider=<id>}. Merely dropping the
 * jar into {@code providers/} changes nothing, which is deliberate — {@link #order()} stays 0, since any
 * positive order would win Keycloak's default-provider resolution and quietly take over every realm's
 * transactional email the moment the jar landed.
 * <p>
 * Configuration is read in {@link #init(Config.Scope)} rather than in the constructor because the
 * constructor also runs during {@code kc.sh build}, inside an image that has none of the runtime
 * environment: anything read there would capture build-time values and look, at runtime, like a
 * configuration that was never applied.
 *
 * @param <C> the service's configuration, together with anything else it keeps between sends, such as an
 *            {@link AccessTokenCache}
 */
public abstract class ApiEmailSenderProviderFactory<C extends SenderConfig> implements EmailSenderProviderFactory {

    /**
     * The name of the SPI this factory belongs to. Used to ask whether this provider is the one the
     * server was told to use, which decides whether a broken configuration is fatal.
     */
    private static final String EMAIL_SENDER_SPI = "emailSender";

    /** Named after the service's class: a server can hold several relocated copies of this one. */
    private final Logger logger = Logger.getLogger(getClass());

    private final String providerId;
    private final String serviceName;

    private C config;
    private SenderConfigurationException configurationError;

    /**
     * @param providerId  what an administrator selects the sender by
     * @param serviceName the service's display name, for messages and logs
     */
    protected ApiEmailSenderProviderFactory(String providerId, String serviceName) {
        this.providerId = providerId;
        this.serviceName = serviceName;
    }

    /**
     * Reads the options. No network call: this runs during the boot of every server that has the jar.
     *
     * @throws SenderConfigurationException when they cannot be used
     */
    protected abstract C configure(SenderOptions options);

    /** @param transport Keycloak's shared HTTP client */
    protected abstract EmailSenderProvider createSender(C config, HttpTransport transport);

    /**
     * Why a request that the HTTP client repeats becomes a second email, for the startup warning about
     * {@code max-retries}, or {@code null} for a service that recognises a repeated request by its
     * idempotency key.
     */
    protected String duplicateReason() {
        return "the " + serviceName + " API has no idempotency key";
    }

    @Override
    public final EmailSenderProvider create(KeycloakSession session) {
        if (config == null) {
            // configurationError is null only if create() ran before init(), which Keycloak does not
            // do — but "throw null" would then surface as a NullPointerException with nothing in it,
            // and a provider that cannot be built should say why.
            throw configurationError != null ? configurationError
                    : new SenderConfigurationException("The " + serviceName + " email sender was not initialised");
        }
        HttpClientProvider httpClientProvider = session.getProvider(HttpClientProvider.class);
        return createSender(config, new KeycloakHttpTransport(httpClientProvider.getHttpClient()));
    }

    @Override
    public final void init(Config.Scope scope) {
        try {
            config = configure(new SenderOptions(providerId, serviceName, scope::get, System::getenv));
            String description = config.description().isEmpty() ? "" : " for " + config.description();
            if (isSelectedEmailSender()) {
                logger.infof("%s email sender configured%s (endpoint %s)", serviceName, description, config.endpoint());
                if (!SenderOptions.isHttps(config.endpoint())) {
                    // The endpoint can come from an environment variable meant for a local emulator. A
                    // server that shares that environment would silently send activation links and their
                    // tokens over plaintext to whatever answers there.
                    logger.warnf("The %s endpoint %s is not HTTPS; email, including action"
                            + " tokens, will be sent in clear text", serviceName, config.endpoint());
                }
            } else {
                // Keycloak initialises every factory of an SPI, not only the selected one, so an
                // INFO line here would tell every server in the world that the service is "configured".
                logger.debugf("%s email sender is available%s but the server uses the '%s' sender",
                        serviceName, description, configuredEmailSender());
            }
        } catch (SenderConfigurationException e) {
            configurationError = e;
            if (isSelectedEmailSender()) {
                // Fail the boot rather than start an identity provider that cannot send an
                // activation link, a password reset or an invitation, and would only reveal it the
                // first time a user needed one.
                throw e;
            }
            // The jar is on the classpath but another sender is in use: nothing is wrong.
            logger.debugf("%s email sender is present but not configured (%s); the server is using the '%s' sender",
                    serviceName, e.getMessage(), configuredEmailSender());
        }
    }

    @Override
    public final void postInit(KeycloakSessionFactory factory) {
        if (config == null || !isSelectedEmailSender() || duplicateReason() == null) {
            // The ambient environment can be enough to build a configuration, so without the check on the
            // selected sender a server would be warned about duplicate emails from a provider it does not use.
            return;
        }
        int httpRetries = Config.scope("connectionsHttpClient", "default").getInt("max-retries", 0);
        if (httpRetries > 0) {
            // Keycloak's shared HTTP client retries a request whose bytes already reached the wire
            // when this is set, and it cannot be opted out of per request.
            logger.warnf("spi-connections-http-client--default--max-retries is set to %d: a retried %s request"
                    + " can deliver the same email twice, because %s", httpRetries, serviceName, duplicateReason());
        }
    }

    @Override
    public void close() {
    }

    @Override
    public final int order() {
        return 0;
    }

    @Override
    public final String getId() {
        return providerId;
    }

    private boolean isSelectedEmailSender() {
        return providerId.equals(configuredEmailSender());
    }

    /**
     * Which email sender the server was told to use, resolved the way Keycloak's own session factory
     * resolves it: {@code --spi-email-sender--provider} wins, and only when it is unset does
     * {@code --spi-email-sender--provider-default} apply. Both spellings select a provider, so a
     * check that knew about only one would fail open for operators who used the other.
     */
    private static String configuredEmailSender() {
        String provider = Config.getProvider(EMAIL_SENDER_SPI);
        return provider != null ? provider : Config.getDefaultProvider(EMAIL_SENDER_SPI);
    }
}
