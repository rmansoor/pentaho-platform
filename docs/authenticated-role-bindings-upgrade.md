# Authenticated role permissions on new servers (CWBA-788)

## What changed

On a new server (a fresh repository), the **Authenticated** role now gets three permissions:

- **Read Content** (`org.pentaho.repository.read`)
- **Create Content** (`org.pentaho.repository.create`)
- **Schedule Content** (`org.pentaho.scheduler.manage`)

Before, it got only Read Content. That's because `singleTenantAuthenticatedAuthorityRoleBindingList` in `system/repository.spring.xml` listed only read. When the tenant is first made, that list is saved as the tenant's bindings, and saved bindings take precedence over `bootstrapRoleBindingMap`. So users whose only extra roles are Report Author or Business Analyst could open content but couldn't save, publish or schedule anything. The list now matches the Authenticated entry of `bootstrapRoleBindingMap`.

Upstream Pentaho CE (`pentaho/pentaho-platform`, 11.0) ships the same read-only list, so this gap comes from upstream.

## Existing servers

**Nothing changes on an existing server.** Its bindings were saved in the repository when it was first set up, and this list is only used when a tenant is made. An administrator may have changed them on purpose, so they are left alone.

To give Authenticated the new defaults on an existing server, an administrator does one of the following:

- **Helix console:** Administration → **Permissions**. In the **Authenticated** column, tick **Create Content** and **Schedule Content**, then save.
- **REST:** `PUT /pentaho/api/userroledao/roleAssignments` with
  `{"assignments":[{"roleName":"Authenticated","logicalRoles":["org.pentaho.repository.read","org.pentaho.repository.create","org.pentaho.scheduler.manage"]}]}`.
  This replaces the role's whole list, so include any other permissions Authenticated already has.

Only do this if every signed-in user should be able to save and schedule. To keep authoring to some users, give Create Content and Schedule Content to their roles (for example Report Author) instead.

## Checking

On a new server, sign in as a user with no roles except Authenticated and save a file in their home folder. It should save. On an existing server, the Permissions tab shows what Authenticated has now.
