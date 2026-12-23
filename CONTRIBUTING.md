# Contributing

Thanks for helping. Bug reports, documentation fixes and pull requests are all welcome.

## Before you start

- **Security problems** go through [SECURITY.md](SECURITY.md), never through a public issue.
- **Larger changes**: open an issue first, so that we can agree on the approach before you write the code.

## Development

You need JDK 21 and Maven.

```bash
mvn test     # unit tests
mvn verify   # unit tests plus the integration tests on a real Keycloak distribution
```

`core` holds the code every email service needs, and each service has its own module, such as `aws-ses`. The jar to
install is `<module>/target/keycloak-email-sender-<module>-<version>.jar`: it contains the core classes, relocated into
the service's package.

The tests in `integration-tests` download the Keycloak distribution from Maven Central, start it with the packaged
jar deployed, and check the request that reaches a stub of the service's API. They need no account with any email
service. Run them with `mvn verify` from the root, because they test the jar that the build has just packaged.

## Adding a service

Open an issue first. Then follow the recipe and the design rules in [AGENTS.md](AGENTS.md), and write the service's
guide from [docs/providers/_template.md](docs/providers/_template.md).

## Pull requests

- One concern per pull request, with tests that fail without the change.
- Keep each jar free of extra dependencies: use what Keycloak already ships, in `provided` scope.
- Behaviour that is visible to users goes into [CHANGELOG.md](CHANGELOG.md) under *Unreleased*.
- CI (`mvn verify`) must be green.

## Releases

All modules share one version. Maintainers release by setting it with
`mvn versions:set -DnewVersion=X.Y.Z -DgenerateBackupPoms=false`, updating the changelog, and pushing a `vX.Y.Z` tag.
The release workflow builds and tests the project, publishes the jar of every service with its SHA-256, and attaches a
signed build provenance attestation to each, which you can check with
`gh attestation verify <jar> --repo lorexoff/keycloak-email-senders`.
