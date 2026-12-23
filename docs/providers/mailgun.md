# Mailgun

Provider id `mailgun`, jar `keycloak-email-sender-mailgun-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

This provider sends realm email through Mailgun's HTTPS API instead of SMTP. It builds the message the way
Keycloak's SMTP sender does and uploads it unchanged to
[`POST /v3/{domain}/messages.mime`](https://documentation.mailgun.com/docs/mailgun/api-reference/send/mailgun/messages/post-v3--domain-name--messages-mime),
authenticated with HTTP Basic (`api:<key>`).

It needs a **stored secret**, a Mailgun API key: Mailgun documents no way to use a platform identity. The key is a
server option or an environment variable, never a realm setting. Click and open tracking are switched off on every
message.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A Mailgun account with a
  [verified sending domain](https://documentation.mailgun.com/docs/mailgun/user-manual/domains/domains-verify)
  of your own. Unverified domains have a sending limit of 300 emails per day.

## Set up the service

1. [Add and verify the sending domain](https://documentation.mailgun.com/docs/mailgun/user-manual/domains/domains-verify),
   and note its region: US, EU or AU.
2. Create a [domain sending key](https://documentation.mailgun.com/docs/mailgun/api-reference/mg-auth) for that
   domain.
3. Leave the [unsubscribe feature](https://documentation.mailgun.com/docs/mailgun/user-manual/tracking-messages/tracking-unsubscribes)
   **off** on that domain. See [Limits and behaviour to know](#limits-and-behaviour-to-know).

## Install

Download `keycloak-email-sender-mailgun-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's `providers/`
directory. Each release lists the jar's SHA-256. Then select the provider and start the server:

```bash
bin/kc.sh build --spi-email-sender--provider=mailgun
MAILGUN_API_KEY=<sending key> bin/kc.sh start --optimized \
    --spi-email-sender--mailgun--domain=mg.example.com \
    --spi-email-sender--mailgun--region=eu
```

In a container, add the jar and build as in the [container image](../../README.md#container-image) example, with
`KC_SPI_EMAIL_SENDER__PROVIDER=mailgun`. Pass the key at run time from your platform's secret store, not in the image.

Then configure the realm email settings. The Admin Console requires a *Host*: enter any placeholder, such as
`mailgun`. **Test connection** sends a real email through Mailgun.

## Configuration

All options are set as `--spi-email-sender--mailgun--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__MAILGUN__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `api-key` | `MAILGUN_API_KEY` | **required** | API key, preferably a domain sending key. |
| `domain` | `MAILGUN_DOMAIN` | **required** | Sending domain, a host name such as `mg.example.com`. |
| `region` | | `us` | `us`, `eu` or `au`, the region the domain was created in. |
| `endpoint` | | the region's host | Overrides `https://api.mailgun.net`, `https://api.eu.mailgun.net` or `https://api.au.mailgun.net`. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

## Realm email settings

| Realm setting | What it does with Mailgun |
|---|---|
| From, From display name | `From` header of the message |
| Reply to, Reply to display name | `Reply-To` header, defaulting to From as with SMTP |
| Envelope from | Ignored, with one warning per server: Mailgun sets the SMTP envelope sender itself |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

## Permissions

Use a [domain sending key](https://documentation.mailgun.com/docs/mailgun/api-reference/mg-auth), not the primary
account key. A sending key can only send, through `/messages` and `/messages.mime`, for the domain it was created
in. Whoever obtains it can send email as that domain until you delete the key. The primary account key can change
everything in the account, for every domain.

## Limits and behaviour to know

- **Accepted is not delivered.** Mailgun
  [drops messages](https://documentation.mailgun.com/docs/mailgun/user-manual/tracking-messages/tracking-failures) to
  addresses on its suppression lists (earlier bounce, unsubscribe or spam complaint). Expect Keycloak to report
  success for them: Mailgun's documentation does not say so explicitly, but it reports the drop as an event and a
  `permanent_fail` webhook. If a user never receives anything, look at the domain's *Suppressions* and logs.
- **Unsubscribe footer.** With the unsubscribe feature on, Mailgun can add a footer to each email, and an
  unsubscribed user stops receiving password resets. No per-message switch for it is documented.
- **Tracking** is switched off per message (`o:tracking`, `o:tracking-clicks`, `o:tracking-opens`), so action links
  are not rewritten.
- **Region.** The `region` must be the domain's. Mailgun states that message data stays in its region, and that
  some account data, including API keys except AU ones, is replicated globally. AU is available by contract only.
- **Size.** Mailgun's maximum message size is 25 MB.
- **One attempt per email.** Mailgun documents no idempotency key, and rate limits (HTTP 420 and 429) and server errors
  are reported as temporary. The provider never sends a message again. If
  `spi-connections-http-client--default--max-retries` is set, Keycloak's shared HTTP client can repeat a request and
  deliver the email twice; the provider logs a warning at startup.
- **Internationalised domains** in addresses are refused; configure the `xn--…` form.
- **Not tried with a real account.** The provider is tested against a stub of the documented API.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `Mailgun rejected the message (HTTP 401): …` | Wrong or deleted key, a sending key of another domain, or the wrong `region`. |
| `Mailgun rejected the message (HTTP 404): …` | The domain does not exist in that region. Check `domain` and `region`. A new domain can also take a moment to appear. |
| `… [temporary: Mailgun is limiting the sending rate, try again later]` | A rate limit (HTTP 420 or 429). Send again later. |
| `… [temporary: Mailgun failed to handle the request, try again later]` | A Mailgun server error. Send again later. |
| `Could not reach Mailgun at …` | No network path to the API host, or a timeout. The email may still have been accepted. |
| `'…' is not a valid Mailgun sending domain` | `domain` must be the domain name alone, without scheme or path. |
| No error, but no email | The address is probably suppressed. Check the domain's *Suppressions* and logs. |
| The provider is not used | Run `kc.sh build` after selecting it, or start without `--optimized`. |
