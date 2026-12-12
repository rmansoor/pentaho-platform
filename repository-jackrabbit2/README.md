# Repository on Jackrabbit 2 (retired from the server)

The server runs Apache Jackrabbit Oak only (CWBA-182). This module holds what is left of the Jackrabbit 2 backend, so
that `jackrabbit-core` is no longer in the WAR:

- Pentaho's Jackrabbit 2 security: `SpringSecurityLoginModule`, `SpringSecurityPrincipalProvider`, the ACL provider and
  entry collectors (`org.apache.jackrabbit.core.security.authorization.acl`), `PentahoUserManagerImpl`, and
  `TestPrincipalProvider` for tests.
- `Jackrabbit2RepositoryBackend`, which starts a Jackrabbit 2 repository from its `repository.xml`.
- `Jackrabbit2UserManagerProvider`, registered as the user role DAO's default (`META-INF/services`): a DAO with no
  provider set uses it when this jar is on the classpath. On the server, the Oak backend always sets its own.
- `RepositoryCleaner`, Jackrabbit 2's data store garbage collection.
- `jackrabbit-core` itself (and `jackrabbit-data`).

## Who uses it

- **The migration tool** (`repository-oak-migration`), which reads Jackrabbit 2 repositories and moves them into Oak.
  The server zip ships this jar and `jackrabbit-core` in `migrate-repository/lib`.
- **Tests**: `repository-oak` (the upgrade probes, the password hash check, and the repository ITs' Jackrabbit 2
  comparisons) and `extensions` (tests that start Jackrabbit 2), in test scope only.

## Running the repository ITs on Jackrabbit 2

The repository module has no backend of its own: its ITs run from here on Jackrabbit 2, and from `repository-oak` on
Oak (`-Poak-its`).

```
mvn -pl repository-jackrabbit2 test -Pjackrabbit2-its -Dtest='*IT,!DefaultUnifiedRepositoryJaxwsWebServiceIT' \
    -Dsurefire.failIfNoSpecifiedTests=false
```

The next step of CWBA-182 drops the dual-engine code that only serves Jackrabbit 2, and these runs with it.
