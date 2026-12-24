# Jackrabbit 2 test fixtures (retired from the server)

The server runs Apache Jackrabbit Oak only (CWBA-182). This module keeps Pentaho's Jackrabbit 2 classes out of the
WAR:

- Pentaho's Jackrabbit 2 security: `SpringSecurityLoginModule`, `SpringSecurityPrincipalProvider`, the ACL provider and
  entry collectors (`org.apache.jackrabbit.core.security.authorization.acl`), `PentahoUserManagerImpl`, and
  `TestPrincipalProvider`.
- `Jackrabbit2RepositoryBackend`, which starts a Jackrabbit 2 repository from its `repository.xml`.
- `Jackrabbit2UserManagerProvider`, registered as the user role DAO's default (`META-INF/services`) when this jar is on
  the classpath.
- `RepositoryCleaner`, Jackrabbit 2's data store garbage collection.

## Who uses it

Only tests, in test scope. `repository-oak` uses it for its upgrade probes and the password hash compatibility test;
`repository-oak-migration` uses it to build Jackrabbit 2 sources shaped like Pentaho's repositories.

The migration tool itself does not need it. It reads Jackrabbit 2 with Jackrabbit's default security (`SourceConfig`),
so it depends on `jackrabbit-core` alone, and its download (`helix-repository-migration-<version>.zip`, CWBA-661)
ships `jackrabbit-core` and `jackrabbit-data` in `migrate-repository/lib`.

The repository and extensions ITs run on Oak only (`-Poak-its` in `repository-oak` and `extensions`).
