# Postmark

Provider id `postmark`, jar `keycloak-email-sender-postmark-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

This provider sends Keycloak's realm email through Postmark's
[Email API](https://postmarkapp.com/developer/api/email-api) (`POST /email`) instead of SMTP. It authenticates with a
**server API token**, which is a **stored secret**: Postmark documents no way to send without one. Give it to Keycloak
as a server option or an environment variable, never in the realm's email settings.

Each email is one request with the realm's sender and reply-to, the subject and the text and HTML bodies. Open and
link tracking are switched off on every message.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A Postmark account that has been approved. While approval is pending, Postmark only sends to recipients on the same
  domain as the From address.
- A confirmed Sender Signature or a verified domain for the realm's From address.

## Set up the service

1. [Verify your domain](https://postmarkapp.com/developer/user-guide/managing-your-account/managing-sender-signatures)
   (recommended) or confirm a Sender Signature. Set up
   [DKIM and the Return-Path](https://postmarkapp.com/support/article/1002-getting-started-with-postmark) for the
   domain.
2. Create a **Server** that only Keycloak uses.
3. Copy that server's token from its *API Tokens* tab.
4. Send through a **transactional** message stream, such as the default `outbound`. Do not use a broadcast stream:
   Postmark
   [adds an unsubscribe link and `List-Unsubscribe` headers](https://postmarkapp.com/support/article/1299-how-to-include-a-list-unsubscribe-header)
   to what goes through one, which does not belong on a password reset.

To try the setup without delivering anything, use the token
[`POSTMARK_API_TEST`](https://postmarkapp.com/developer/api/overview), which only validates the request, or a
[sandbox server](https://postmarkapp.com/developer/user-guide/sandbox-mode/server-sandbox-mode), which records the
messages. Sandbox messages count towards the monthly volume, and a server's type cannot be changed after it is created.

## Install

**1. Install the provider.** Download `keycloak-email-sender-postmark-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's `providers/`
directory. Each release lists the jar's SHA-256.

**2. Select it, build the server and give it the token.**

```bash
bin/kc.sh build --spi-email-sender--provider=postmark
POSTMARK_SERVER_TOKEN=<server token> bin/kc.sh start --optimized
```

**3. Configure the realm email settings as usual.** The Admin Console still requires a *Host*: enter any placeholder,
such as `postmark`. **Test connection** then sends a real test email through Postmark.

### Container image

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.4 AS builder
# Replace <version> and <sha256> with the values of the release you install.
ADD --chmod=644 \
    --checksum=sha256:<sha256> \
    https://github.com/lorexoff/keycloak-email-senders/releases/download/v<version>/keycloak-email-sender-postmark-<version>.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=postmark
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.4
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

At run time, set `POSTMARK_SERVER_TOKEN` from your platform's secret store.

## Configuration

All options are set as `--spi-email-sender--postmark--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__POSTMARK__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `server-token` | `POSTMARK_SERVER_TOKEN` | **required** | Server API token of the server that sends. |
| `message-stream` | | `outbound` | Id of the transactional message stream to send through. |
| `endpoint` | | `https://api.postmarkapp.com` | Base URL of the API, to which `/email` is appended. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

## Realm email settings

| Realm setting | What it does with Postmark |
|---|---|
| From, From display name | `From`, as `Name <address>`. The address must be a confirmed Sender Signature or on a verified domain. |
| Reply to, Reply to display name | `ReplyTo`, defaulting to From as with SMTP |
| Envelope from | Ignored, with one warning per server. Postmark sets the envelope sender to the Return-Path configured for the domain. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

## Permissions

The narrowest credential is a **server token** of a server dedicated to Keycloak. Postmark documents no send-only scope,
so whoever holds the token can use everything that server token reaches, not only send. Do not use an account token:
it manages the whole account and cannot send.

## Limits and behaviour to know

- **Data residency.** Postmark states that its data and servers are in the United States and that it has no plans to add
  servers in the EU ([EU data protection](https://postmarkapp.com/eu-privacy)).
- **Tracking.** A server's settings can turn open and link tracking on. The provider sends `TrackOpens: false` and
  `TrackLinks: "None"` with every message, so action links are not rewritten.
- **Suppressed recipients.** After a hard bounce, a spam complaint or a manual suppression, Postmark refuses the address
  on that message stream (code 406) until it is
  [reactivated](https://postmarkapp.com/support/article/903-an-address-has-been-marked-as-inactive-how-can-i-reactivate-it).
- **Size and length.** The text and HTML bodies can be up to 5 MB each and a message up to 10 MB
  ([limits](https://postmarkapp.com/support/article/1056-what-are-the-attachment-and-email-size-limits)). `From`, with the
  display name, can be up to 255 characters and the subject up to 2,000
  ([guide](https://postmarkapp.com/developer/user-guide/send-email-with-api/send-a-single-email)). The provider does not
  check these: Postmark refuses what is too long.
- **One attempt per email.** The API documents no idempotency key. The provider never sends a message again. If
  `spi-connections-http-client--default--max-retries` is set, Keycloak's shared HTTP client can repeat a request and
  deliver the email twice; the provider logs a warning at startup.
- **Accepted is not delivered.** The message id is logged at debug level; look it up in the server's activity in
  Postmark.
- **Non-ASCII display names.** They are sent as UTF-8 in the JSON. Postmark's API pages do not say how it treats them.
- **Not tried with a real account.** The provider is tested against a stub of the documented API.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

Messages start with `Postmark rejected the message (HTTP <status>, <code>): <Postmark's text>`; the advice in brackets
is added by the provider.

| Message | Cause and fix |
|---|---|
| `…(HTTP 401, 10)… [check that server-token is the Server API token of the sending server, not an account token]` | The token is wrong or of the wrong type. |
| `…(HTTP 422, 300)… [check the realm's From and Reply to settings]` | Postmark could not accept a field, for example an invalid or too long address. Its text says which. |
| `…(HTTP 422, 406)… [the recipient is suppressed: reactivate the address under Suppressions of the message stream]` | The address bounced, complained or was suppressed by hand. |
| `…(HTTP 422, 412)… [the account is pending approval: until then it can only send to the From domain]` | Request approval of the account. |
| `…(HTTP 422, 413)… [the account is not approved to send: contact Postmark]` | Contact Postmark support. |
| `…(HTTP 422, 1235)… [the message-stream option names a stream that the server does not have]` | Correct `message-stream`, or create the stream on that server. |
| `…(HTTP 413…)… [the message is larger than Postmark accepts]` | The email is over the size limit, usually because of the realm's email theme. |
| `…[temporary: try again later]` | HTTP 429 or 5xx. The email was not resent: repeat the action later. |
| `Could not reach Postmark at api.postmarkapp.com: …` | No outbound HTTPS to Postmark, or it did not answer in time. |
| The provider is not used | Run `kc.sh build` after selecting it, or start without `--optimized`. |
