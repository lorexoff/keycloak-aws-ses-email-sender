# Contributing

Thanks for helping. Bug reports, documentation fixes and pull requests are all welcome.

## Before you start

- **Security problems** go through [SECURITY.md](SECURITY.md), never through a public issue.
- **Larger changes**: open an issue first, so that we can agree on the approach before you write the code.

## Development

You need JDK 21 and Maven.

```bash
mvn test     # unit tests
mvn verify   # unit tests plus the integration test on a real Keycloak distribution
```

The integration test downloads the Keycloak distribution from Maven Central, starts it with the provider
deployed, and checks the signed request that reaches a stub of the SES API. It needs no AWS account.

## Pull requests

- One concern per pull request, with tests that fail without the change.
- Keep the jar free of extra dependencies: use what Keycloak already ships, in `provided` scope.
- Behaviour that is visible to users goes into [CHANGELOG.md](CHANGELOG.md) under *Unreleased*.
- CI (`mvn verify`) must be green.

## Releases

Maintainers release by bumping the version in `pom.xml`, updating the changelog, and pushing a `vX.Y.Z` tag. The
release workflow builds and tests the jar, publishes it with its SHA-256, and attaches a signed build provenance
attestation, which you can check with `gh attestation verify <jar> --repo lorexoff/keycloak-aws-ses-email-sender`.
