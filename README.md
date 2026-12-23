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
  <a href="#upgrading-from-1x">Upgrading from 1.x</a>
</p>

---

## Services

Each service is its own jar, `keycloak-email-sender-<id>-<version>.jar`. Install only the one you use.

| Service | Provider id | Authentication | Stored secret | Regions | Guide |
|---|---|---|---|---|---|
| Amazon SES | `aws-ses` | IAM role (AWS Signature Version 4) | None with an IAM role | Per region of the verified identity | [Guide](docs/providers/aws-ses.md) |
| Microsoft 365 | `microsoft-365` | Entra ID workload identity federation | None with federation | [Global and national clouds](https://learn.microsoft.com/en-us/graph/deployments) | Not written yet |
| Google Workspace | `google-workspace` | Keyless domain-wide delegation | None with keyless delegation | [No regional endpoints listed](https://gmail.googleapis.com/$discovery/rest?version=v1) | Not written yet |
| SendGrid | `sendgrid` | API key | API key | [Global, EU](https://www.twilio.com/docs/sendgrid/api-reference/mail-send/mail-send) | Not written yet |
| Mailgun | `mailgun` | API key | API key | [US, EU, AU](https://documentation.mailgun.com/docs/mailgun/api-reference/api-overview) | Not written yet |
| Postmark | `postmark` | Server token | Server token | [None documented](https://postmarkapp.com/developer/api/email-api) | Not written yet |
| Resend | `resend` | API key | API key | [Chosen per domain; data stored in the US](https://resend.com/docs/dashboard/domains/regions) | Not written yet |

<!-- TODO(2.0.0): link the six guides under docs/providers/ once the services exist. -->
<!-- TODO(2.0.0): check the Authentication, Stored secret and Regions columns against the code of each service: which national clouds and regions are selectable, and whether Microsoft 365 and Google Workspace also accept a client secret or key file. -->

**Which one should I use?** Usually the service that already sends mail for your domain. To store no secret, use
Amazon SES, Microsoft 365 or Google Workspace. The last two send from a mailbox, with mailbox sending limits
([Exchange Online](https://learn.microsoft.com/en-us/office365/servicedescriptions/exchange-online-service-description/exchange-online-limits),
[Google Workspace](https://knowledge.workspace.google.com/admin/gmail/gmail-sending-limits-in-google-workspace)):
check them against your volume.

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
- **Secrets:** API keys and client secrets are server options or environment variables, never realm email settings.

Each service's guide lists its own options and says what the realm email settings do with it.

## Security

These hold for every service:

- **No secret in the realm's email settings**, which are stored in the database and exported with the realm.
- **No vendor SDK.**
- **Internationalised domains are refused, not converted.** Java's punycode conversion maps some domains onto
  different ones (`straße.de` becomes `strasse.de`), so a password reset could reach someone else
  (CVE-2026-133227). Configure the ASCII-compatible form (`xn--…`).
- **One attempt per email**, so that the provider does not send it twice.
- **Bounded I/O:** finite timeouts and capped response sizes.
- **Email addresses are redacted** from error messages.

<!-- TODO(2.0.0): confirm each of these against every service's code before release. -->

To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Upgrading from 1.x

1. Remove `keycloak-aws-ses-email-sender-<version>.jar` from `providers/`.
2. Add `keycloak-email-sender-aws-ses-<version>.jar`.
3. Run `kc.sh build`.

The provider id (`aws-ses`) and its options are unchanged.

<!-- TODO(2.0.0): confirm that no aws-ses option changed. -->

## Compatibility

| Version | Keycloak | Status |
|---|---|---|
| **2.0.x** | 26.8.4 | Supported |
| 1.0.1 | 26.8.3 | Superseded, upgrade to 2.0.x |
| 1.0.0 | 26.8.2 | Affected by CVE-2026-133227, do not use |

<!-- TODO(2.0.0): set the Keycloak version the release is built and tested against. -->

## Building from source

JDK 21 and Maven:

```bash
mvn verify
```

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
