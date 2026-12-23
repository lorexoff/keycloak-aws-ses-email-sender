<p align="center">
  <img src="docs/assets/banner.svg" alt="Keycloak email senders: realm email delivered through the HTTP API of your email service instead of SMTP" width="100%">
</p>

<p align="center">
  <a href="https://github.com/lorexoff/keycloak-email-senders/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/lorexoff/keycloak-email-senders?label=release&color=ff9900"></a>
  <a href="https://github.com/lorexoff/keycloak-email-senders/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/lorexoff/keycloak-email-senders/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Keycloak 26.8" src="https://img.shields.io/badge/Keycloak-26.8-4d9fff">
  <a href="LICENSE"><img alt="License: Apache 2.0" src="https://img.shields.io/badge/license-Apache%202.0-blue"></a>
</p>

<p align="center">
  <b>Keycloak extensions that send realm email through the HTTP API of your email service instead of SMTP.</b>
</p>

<p align="center">
  <a href="#services">Services</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#configuration">Configuration</a> ·
  <a href="#security">Security</a> ·
  <a href="#upgrading-from-10x">Upgrading from 1.0.x</a>
</p>

---

## Services

Each service is its own jar, `keycloak-email-sender-<id>-<version>.jar`. Install only the one you use.

| Service | Provider id | Authentication | Stored secret | Regions | Guide |
|---|---|---|---|---|---|
| Amazon SES | `aws-ses` | AWS credential chain, such as an IAM role | None with an IAM role; access keys otherwise | `region`: the SES region of the verified identity | [Guide](docs/providers/aws-ses.md) |
| Microsoft 365 | `microsoft-365` | Entra ID: workload identity federation or client secret | None with federation; the client secret otherwise | `cloud`: `global`, `us-gov`, `us-dod`, `china` | [Guide](docs/providers/microsoft-365.md) |
| Google Workspace | `google-workspace` | Domain-wide delegation: platform identity or key file | None with a platform identity; the key file otherwise | No option: one global API address | [Guide](docs/providers/google-workspace.md) |
| SendGrid | `sendgrid` | API key | API key | `region`: `global`, `eu` | [Guide](docs/providers/sendgrid.md) |
| Mailgun | `mailgun` | API key | API key | `region`: `us`, `eu`, `au` | [Guide](docs/providers/mailgun.md) |
| Postmark | `postmark` | Server token | Server token | No option. [Data is kept in the US](https://postmarkapp.com/eu-privacy) | [Guide](docs/providers/postmark.md) |
| Resend | `resend` | API key | API key | No option: chosen per domain. [Account data and logs are kept in the US](https://resend.com/docs/dashboard/domains/regions) | [Guide](docs/providers/resend.md) |

**Which one should I use?** Usually the service that already sends mail for your domain.

- **No stored secret:** Amazon SES, Microsoft 365 or Google Workspace.
- **Many emails:** not Microsoft 365 or Google Workspace, which send from a mailbox with mailbox sending limits.
- **An EU endpoint:** Amazon SES (an EU region), SendGrid (`region=eu`, on a Pro plan or above) or Mailgun
  (`region=eu`).

Microsoft 365, Google Workspace, SendGrid, Mailgun, Postmark and Resend were written from the vendors' documentation and
tested against stubs of their APIs, **not yet with real accounts**. Try the one you choose with **Test connection** before
you rely on it, and please [report](https://github.com/lorexoff/keycloak-email-senders/issues) what you find.

## Quick start

With Amazon SES as the example; the [SES guide](docs/providers/aws-ses.md) has the IAM policy and the rest.

1. Download `keycloak-email-sender-aws-ses-<version>.jar` from the
   [latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's
   `providers/` directory. Each release lists the SHA-256 of its jars.

2. Select the provider and build the server:

   ```bash
   bin/kc.sh build --spi-email-sender--provider=aws-ses
   bin/kc.sh start --optimized --spi-email-sender--aws-ses--region=eu-central-1
   ```

3. In the realm's email settings, set *From* and enter any placeholder as *Host* (the console requires one; it is
   ignored), then use **Test connection**, which sends a real email.

### Container image

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.4 AS builder
# Replace <version> and <sha256> with the values of the release you install.
ADD --chmod=644 \
    --checksum=sha256:<sha256> \
    https://github.com/lorexoff/keycloak-email-senders/releases/download/v<version>/keycloak-email-sender-aws-ses-<version>.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=aws-ses
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.4
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

`--checksum` makes the build fail if the downloaded jar is not the released one.

## Configuration

- **Select one provider** with `kc.sh build --spi-email-sender--provider=<id>`. It is a build-time option, and it
  applies to the whole server: all realms send through the same service.
- **Set options** as `--spi-email-sender--<id>--<option>`, or as the environment variable
  `KC_SPI_EMAIL_SENDER__<ID>__<OPTION>`, with dashes turned into underscores.
- **Timeouts:** `connect-timeout` and `read-timeout`, in milliseconds, default `10000`. The realm's *Connection
  timeout* and *Timeout*, when set, take precedence.
- **Secrets:** API keys, client secrets and key files are given by server options or environment variables, never by
  realm email settings.

Each service's guide lists its own options and says what the realm email settings do with it.

## Security

These hold for every service:

- **No secret in the realm's email settings**, which are stored in the database and exported with the realm.
- **No vendor SDK.**
- **Internationalised domains are refused, not converted.** Java's punycode conversion maps some domains onto
  different ones (`straße.de` becomes `strasse.de`), so a password reset could reach someone else
  (CVE-2026-133227). Configure the ASCII-compatible form (`xn--…`).
- **Addresses with a quoted local part are refused**, such as `"a,b"@example.com`: the quotes can hide a second
  address.
- **One attempt per email.** The providers never send a message again. Keycloak's shared HTTP client can repeat a
  request when `spi-connections-http-client--default--max-retries` is set, which can deliver the email twice: leave it
  unset. The providers log a warning at startup when it is set. Resend is the exception: a repeated request carries the
  same idempotency key, so it is not a second email.
- **Bounded I/O:** finite timeouts, response bodies capped at 1 MiB, and no redirects followed.
- **Recipients are not logged** by the providers, and addresses are redacted from a service's error text. An address
  that the provider itself refuses is quoted in the error message, so that you can correct it.

With Microsoft 365 and Google Workspace, every realm sends from the mailbox in the `sender` option, which only the
server's administrator can set. That mailbox keeps a copy of every email, with its password reset and activation links,
in *Sent Items* or *Sent*: see [Microsoft 365](docs/providers/microsoft-365.md#copies-in-sent-items) and
[Google Workspace](docs/providers/google-workspace.md#limits-and-behaviour-to-know).

To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Upgrading from 1.0.x

1. Remove `keycloak-aws-ses-email-sender-<version>.jar` from `providers/`.
2. Add `keycloak-email-sender-aws-ses-<version>.jar`.
3. Run `kc.sh build`.

The provider id (`aws-ses`) and its options are unchanged. What does change:

- An `endpoint` that contains a user name or a password is refused at startup.
- `AWS_CONTAINER_CREDENTIALS_FULL_URI` and `AWS_EC2_METADATA_SERVICE_ENDPOINT` are refused when they contain a user name
  or a password. Before, it was ignored.
- Addresses with a quoted local part are refused.
- Error messages are worded differently: they name options in Keycloak's current form, such as
  `--spi-email-sender--aws-ses--region`, and show the text from Amazon SES on one line, cut at 500 characters.
- Control characters in the From and Reply-To display names are replaced with a space.

## Compatibility

| Version | Keycloak | Status |
|---|---|---|
| **1.1.x** | 26.8.4 | Supported |
| 1.0.1 | 26.8.3 | Superseded, upgrade to 1.1.x |
| 1.0.0 | 26.8.2 | Affected by CVE-2026-133227, do not use |

## Building from source

JDK 21 and Maven:

```bash
mvn verify
```

The jar to install is `<module>/target/keycloak-email-sender-<module>-<version>.jar`. The modules:

| Module | Content |
|---|---|
| `core` | What every email service needs: the message, the address checks and the HTTP transport. Not installed on its own. |
| One per service, such as `aws-ses` | That service's sender. Its jar contains the core classes, relocated into its own package. |
| `integration-tests` | Runs each packaged jar in a real Keycloak distribution. Not released. |

`mvn test` runs the unit tests. `mvn verify` also runs the integration tests, which start a real Keycloak
distribution with a provider deployed and check the request that reaches a stub of the service's API. They need
network access to Maven Central and no account with any email service.

## Contributing

Issues and pull requests are welcome, including new services. Please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## Maintainers

- [lorexoff](https://github.com/lorexoff)
- [Bosiux](https://github.com/Bosiux) — bosio@linux.it

## Support

These extensions are maintained for two years from the first release, tracking each new Keycloak release.
If they see real use, the maintainers will consider extending support for a further period.

## License

Apache License 2.0, see [LICENSE](LICENSE).

<sub>Amazon Web Services, AWS, Amazon SES, Microsoft, Microsoft 365, Google, Google Workspace, Gmail, Twilio,
SendGrid, Mailgun, Postmark, Resend and Keycloak are trademarks of their respective owners. This project is
independent and is not affiliated with or endorsed by any of them.</sub>
