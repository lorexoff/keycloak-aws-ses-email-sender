# SendGrid

Provider id `sendgrid`, jar `keycloak-email-sender-sendgrid-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

Sends realm email through the [SendGrid v3 Mail Send API](https://www.twilio.com/docs/sendgrid/api-reference/mail-send/mail-send)
(`POST /v3/mail/send`) over HTTPS, authenticated with an API key. The key is **a stored secret**: it lives in
a server option or environment variable, never in the realm's settings. SendGrid documents no secret-less
alternative.

The provider sends the subject, the bodies, the sender, the reply-to and the one recipient as JSON fields.
SendGrid builds the MIME message from them, so headers and encodings are SendGrid's, not Keycloak's SMTP ones.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A SendGrid account with a verified [Sender Identity](https://www.twilio.com/docs/sendgrid/for-developers/sending-email/sender-identity) for the
  realm's *From* address: an authenticated domain, or for testing only a verified single sender.
- For EU sending, a Pro plan or above, an EU IP address and an EU regional subuser
  ([SendGrid](https://www.twilio.com/docs/sendgrid/api-reference/mail-send/mail-send)).

## Set up the service

1. [Authenticate your domain](https://www.twilio.com/docs/sendgrid/ui/account-and-settings/how-to-set-up-domain-authentication) (recommended), or
   [verify a single sender](https://www.twilio.com/docs/sendgrid/ui/sending-email/sender-verification).
2. [Create an API key](https://www.twilio.com/docs/sendgrid/ui/account-and-settings/api-keys) with the narrowest [permission](#permissions). For
   the EU region, create it in the EU subuser.
3. Check [Tracking](https://www.twilio.com/docs/sendgrid/ui/account-and-settings/tracking) and
   [Suppressions](https://www.twilio.com/docs/sendgrid/ui/sending-email/index-suppressions) (see [below](#limits-and-behaviour-to-know)).

## Install

**1. Install the provider.** Download `keycloak-email-sender-sendgrid-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's
`providers/` directory. Each release lists the jar's SHA-256.

**2. Select it and build the server.**

```bash
bin/kc.sh build --spi-email-sender--provider=sendgrid
export SENDGRID_API_KEY=...   # from your secret store
bin/kc.sh start --optimized
```

Selecting the provider is a build-time option, so it takes effect through `kc.sh build`, not through a restart
alone. In a container or on Kubernetes, set `KC_SPI_EMAIL_SENDER__PROVIDER=sendgrid` at build time and inject
`SENDGRID_API_KEY` from a secret at run time, never into the image. See the
[container image example](../../README.md#container-image).

**3. Configure the realm email settings.** The Admin Console still requires a *Host*: enter any placeholder, such
as `sendgrid`. **Test connection** then sends a real email through SendGrid.

## Configuration

All options are set as `--spi-email-sender--sendgrid--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__SENDGRID__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `api-key` | `SENDGRID_API_KEY` | **required** | API key with Mail Send only. |
| `region` | | `global` | `global` (`https://api.sendgrid.com`) or `eu` (`https://api.eu.sendgrid.com`). |
| `endpoint` | | the region's host | Overrides the host, for a proxy or a test stub. `/v3/mail/send` is appended. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

## Realm email settings

| Realm setting | What it does with SendGrid |
|---|---|
| From, From display name | `from`. Must match a verified Sender Identity. |
| Reply to, Reply to display name | `reply_to`, defaulting to From as with SMTP. |
| Envelope from | Ignored, with one warning per server: SendGrid sets the envelope sender and receives the bounces. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

## Permissions

Create a **Custom Access** key and grant only **Mail Send** (scope `mail.send`). A leaked key with that
permission can still send email as any verified sender of the account, including convincing phishing from your
domain: store it as a secret, and delete and replace it if it leaks.

## Limits and behaviour to know

- **Tracking is switched off on every message** (click, open, subscription and Google Analytics), whatever the
  account settings say, so action links are not rewritten and no unsubscribe footer is added.
  The account's custom footer is switched off per message too. No other account-level mail setting is
  overridden.
- **Suppressed recipients.** A recipient on a suppression list (bounce, spam report, unsubscribe) is accepted
  with 202 and then dropped, so Keycloak reports success and nothing arrives. A recipient who
  [unsubscribed](https://www.twilio.com/docs/sendgrid/ui/sending-email/index-suppressions) can therefore no longer receive password resets.
  The provider does not bypass suppression lists: check them in the SendGrid console when a user reports
  missing email. That the response is exactly 202 has not been checked with a real account.
- **EU region.** `region=eu` only selects the EU host. Regional sending also needs the plan, EU IP address and EU
  subuser described under [Requirements](#requirements), and a key created in that subuser.
- **Size.** SendGrid limits a message to 30 MB.
- **Non-ASCII.** SendGrid states that Unicode is not supported in the `from` field. Whether that includes the
  display name is not documented and was not tried with a real account.
- **One attempt per email.** The API documents no idempotency key, and a 429 or 5xx is reported as temporary. The
  provider never sends a message again. If `spi-connections-http-client--default--max-retries` is set, Keycloak's shared
  HTTP client can repeat a request and deliver the email twice; the provider logs a warning at startup.
- **Accepted is not delivered.** The server log records the `X-Message-ID` at DEBUG level.
- **Not tried with a real account.** The provider is tested against a stub of the documented API.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `SendGrid rejected the message (HTTP 401): …` | The key is wrong or deleted, or it belongs to another region. |
| `SendGrid rejected the message (HTTP 403): …` | The *From* address does not match a verified Sender Identity, the key lacks Mail Send, or SendGrid blocked the account for repeated bad requests. |
| `SendGrid rejected the message (HTTP 400): <field>: …` | SendGrid refused the named field. |
| `… (HTTP 429) … [temporary: try again later]` | Rate limited. Send again later. |
| `… (HTTP 500) [temporary: try again later]` | SendGrid's side. Send again later. |
| `Could not reach SendGrid at …` | Network, proxy or egress rules. |
| `No api-key configured for the SendGrid email sender` | Set `SENDGRID_API_KEY` or the option. |
| The email is accepted but never arrives | Check the suppression lists and Email Activity in SendGrid. |
| The provider is not used | Run `kc.sh build` after selecting it, or start without `--optimized`. |
