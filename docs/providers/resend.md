# Resend

Provider id `resend`, jar `keycloak-email-sender-resend-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

The provider sends realm email through the [Resend send email API](https://resend.com/docs/api-reference/emails/send-email)
(`POST https://api.resend.com/emails`) instead of SMTP. It authenticates with a Resend API key, so **one secret is
stored**, in the server's configuration or environment and never in the realm settings.

The API takes no complete MIME message: the sender, the recipient, the reply-to address, the subject and the two
bodies go as separate fields, and Resend builds the message.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A Resend account and a [verified domain](https://resend.com/docs/dashboard/domains/introduction) for the realm's
  *From* address.
- Outbound HTTPS from Keycloak to `api.resend.com`.

## Set up the service

1. [Add and verify the domain](https://resend.com/docs/add-a-domain) that the realm sends from.
2. Leave [open and click tracking](https://resend.com/docs/dashboard/domains/tracking) **off** on that domain. It is
   off by default. The send request has no field that turns it off, and click tracking rewrites links, so password
   reset and activation links would pass through Resend's tracking subdomain.
3. [Create an API key](https://resend.com/docs/create-an-api-key) with
   [Sending access](https://resend.com/docs/dashboard/api-keys/permissions), limited to that domain.

## Install

Download `keycloak-email-sender-resend-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's `providers/`
directory. Each release lists the jar's SHA-256. Then select the provider and build the server:

```bash
bin/kc.sh build --spi-email-sender--provider=resend
export RESEND_API_KEY=...   # from your secret store
bin/kc.sh start --optimized
```

**Test connection** in the realm's email settings sends a real email through Resend.

### Container image

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.4 AS builder
# Replace <version> and <sha256> with the values of the release you install.
ADD --chmod=644 --checksum=sha256:<sha256> \
    https://github.com/lorexoff/keycloak-email-senders/releases/download/v<version>/keycloak-email-sender-resend-<version>.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=resend
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.4
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

At run time, set `RESEND_API_KEY` from your platform's secret store.

## Configuration

All options are set as `--spi-email-sender--resend--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__RESEND__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `api-key` | `RESEND_API_KEY` | **required** | The API key. |
| `endpoint` | | `https://api.resend.com` | Base URL of the API, for a stub or a gateway. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

Prefer the environment variable: a key given on the command line shows in the process list.

## Realm email settings

| Realm setting | What it does with Resend |
|---|---|
| From, From display name | `from`. The address must be on a verified domain. |
| Reply to, Reply to display name | `reply_to`, defaulting to From as with SMTP |
| Envelope from | Ignored, with one warning per server: Resend sets the Return-Path from the domain's own [return path subdomain](https://resend.com/docs/dashboard/domains/custom-return-path), `send` by default. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

**Test connection** sends a real email through Resend.

## Permissions

A **Sending access** key limited to one domain is enough. If it leaks, it can send email from that domain, which
includes convincing password reset messages, but it cannot read sent email, contacts or other account data. A
**Full access** key can do everything on the account: do not use one here.

## Limits and behaviour to know

- **One attempt per email.** The provider never sends a message again. Each request carries a new
  [`Idempotency-Key`](https://resend.com/docs/dashboard/emails/idempotency-keys), so a request that Keycloak's HTTP
  client repeats (`max-retries`) does not become a second email.
- **Rate and quota.** 10 requests per second per team by default, shared by all its keys. Free accounts have 100
  emails a day and 3,000 a month, received email included. See
  [quotas and limits](https://resend.com/docs/knowledge-base/account-quotas-and-limits).
- **Suppressed recipients.** Resend [skips sending](https://resend.com/docs/dashboard/emails/email-suppressions) to
  addresses on the team's suppression list (hard bounces, spam complaints, manual entries), across all domains.
  Resend does not document what the send request answers then. If it succeeds, Keycloak reports
  no error for an email that never arrives. Check the logs and suppression list in the Resend dashboard.
- **Text part.** For an HTML-only email the provider sends an empty `text`, because Resend otherwise
  generates a text part from the HTML.
- **Data residency.** The sending [region](https://resend.com/docs/dashboard/domains/regions) is chosen per domain,
  but account data, email metadata and logs are stored in the United States whatever the region. Resend keeps email
  content and logs for 30 days on the plans below Enterprise, and they include the action links.
- **Display names.** Names with commas or quotes are quoted as in RFC 5322 and non-ASCII names are sent as UTF-8.
  Resend documents only the `Name <email@example.com>` form, not how it treats either.
- **Testing.** There is no sandbox. The addresses `delivered@resend.dev`, `bounced@resend.dev`,
  `complained@resend.dev` and `suppressed@resend.dev`
  [simulate events](https://resend.com/docs/dashboard/emails/send-test-emails) and count against the quota.
- **Not tried with a real account.** The provider is tested against a stub of the documented API.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

Errors read `Resend rejected the message (HTTP <status>, <name>): <text from Resend>`. The names are listed in
[Resend's error reference](https://resend.com/docs/api-reference/errors). Email addresses in the text are redacted.

| Symptom | Cause | Fix |
|---|---|---|
| `No api-key configured for the Resend email sender` at startup | Neither the option nor `RESEND_API_KEY` is set | Set one of them |
| `(HTTP 401, validation_error)` or `(HTTP 401, missing_api_key)` | The key is wrong, deleted or inactive | Create a new key |
| `(HTTP 403, validation_error)`, domain not verified | The *From* domain is not verified | Verify the domain, or correct *From* |
| `(HTTP 403, validation_error)`, only testing emails | The sender is `resend.dev`, which reaches only your own address | Send from your verified domain |
| `(HTTP 403)` with no name | A proxy refused the request, or the `User-Agent` header was removed on the way | Check proxies between Keycloak and Resend |
| `(HTTP 429, rate_limit_exceeded) ... [temporary: the same email can succeed later]` | More than the team's requests per second | Ask the user to try again, or ask Resend for a higher limit |
| `(HTTP 429, daily_quota_exceeded)` or `monthly_quota_exceeded` `... [the account's sending quota is used up]` | The plan's quota | Wait for the reset or upgrade |
| `(HTTP 5xx ...) [temporary: the same email can succeed later]` | A fault at Resend | Try again later; see [Resend's status page](https://resend-status.com) |
| `Could not reach Resend at api.resend.com` | DNS, firewall, proxy or timeout | Allow outbound HTTPS from Keycloak. After a read timeout the email may still have been sent |
| Keycloak reports success but no email arrives | Suppressed or bounced recipient, or spam filtering | Look the email up in the Resend dashboard |
