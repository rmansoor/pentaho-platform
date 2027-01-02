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

## Report Author gets Create Content (CWBA-961)

Report Author is the role for people who make reports, and the web Report Designer needs **Create Content** to make or save one. Report Author used to ship with only Publish Content and Schedule Content. On a server made before CWBA-788, where Authenticated has only Read Content, a user whose authoring role was Report Author got "403 Forbidden" on **New report**.

- **New servers:** Report Author is made with Publish Content, Schedule Content and Create Content (`reportAuthor` in `system/defaultUser.spring.xml`).
- **Existing servers:** at the first start with this version, Report Author gets Create Content, but only if it still has exactly Publish Content and Schedule Content. A role an administrator has changed is left as it is, and the server log says so. This happens once (the repository remembers `reportAuthorCreateAdded`), so taking Create Content away again later sticks.

To check: Administration → **Permissions**, the **Report Author** column.

## Business Analyst gets Create Content (CWBA-1043)

Business Analyst publishes content and saves analyses, reports and dashboards, and saving needs **Create Content**. It used to ship with only Publish Content: on a server made before CWBA-788 it could publish, but not save what it made.

- **New servers:** Business Analyst is made with Publish Content and Create Content (`businessAnalyst` in `system/defaultUser.spring.xml`).
- **Existing servers:** at the first start with this version, Business Analyst gets Create Content, but only if it still has exactly Publish Content. A role an administrator has changed is left as it is. This happens once (the repository remembers `businessAnalystCreateAdded`), so taking Create Content away again later sticks.
- **Audit:** each permission start-up gives a role this way (Business Analyst here, Report Author under CWBA-961) is one line on the `org.pentaho.helix.audit.roles` log, naming the role, the permission, what the role had before and what it has now.

To check: Administration → **Permissions**, the **Business Analyst** column, and the server log for `org.pentaho.helix.audit.roles`.

### Release note

Business Analyst can now save analyses, reports and dashboards: it ships with Create Content. On an existing server it gets the permission once at the first start, only if an administrator hasn't changed the role; the audit log records it.

## Pipeline Designer and Design pipelines (CWBA-1522)

Studio Pipelines' designer is opened, and pipelines are saved and run there, with the plugin's own permission **Design pipelines** (`pipelines.design`), no longer with Read Content and Create Content. Report Author and Business Analyst have those to make reports, and they don't design pipelines unless an administrator gives their role Design pipelines.

The plugin declares its permissions (Use pipelines, Design pipelines, Run code steps on workers) in its `helix-plugin.json`; the Plugin Manager lists them in **Administration → Permissions** when the plugin is installed. Administrator holds every permission.

- **New servers:** the role **Pipeline Designer** is made with Use pipelines, Design pipelines, Read Content, Create Content and Execute (`pipelineDesigner` in `system/defaultUser.spring.xml`). No other role, and not Authenticated, gets Design pipelines. Add the people who build pipelines to Pipeline Designer.
- **Existing servers keep their role bindings.** Nothing is taken away or added at start-up. On a server where Studio Pipelines was installed before, Design pipelines was given to the roles that could read content, usually **Authenticated**, that is everyone who signs in, and there is no Pipeline Designer role. An administrator:
  1. makes the role **Pipeline Designer** (Administration → Users & Roles) and, under **Permissions**, gives it Use pipelines, Design pipelines, Read Content, Create Content and Execute, or gives Design pipelines to the existing roles that should design pipelines;
  2. takes Design pipelines away from **Authenticated** and every other role that shouldn't design pipelines;
  3. adds the people who build pipelines to that role.
- Running a saved pipeline from the console (Run now, schedules) doesn't need Design pipelines; it needs what it needed before.

To check: Administration → **Permissions**, the **Studio Pipelines** group; sign in as a user whose roles don't have Design pipelines and open **File › New › Pipeline**: the menu doesn't offer it, and the page says "You can't design pipelines".
