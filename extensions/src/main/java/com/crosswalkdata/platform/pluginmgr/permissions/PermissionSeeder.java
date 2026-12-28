/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerFolders;
import org.pentaho.platform.web.http.api.resources.services.UserRoleDaoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives a plugin permission to roles the first time this server sees it, and forgets the permissions of a plugin
 * removed with its data (CWBA-1114). Runs once per start, when the repository is up. Each binding is written first
 * and recorded after, so a start that stops half way gives nothing twice the next time.
 * <ul>
 *   <li><b>First install</b> (the plugin is new on this server): the plugin's {@code defaultRoles} that exist. A role
 *   that doesn't exist is skipped, not created, and recorded as skipped.</li>
 *   <li><b>Upgrade</b> (the plugin was here before its permission existed, it ships with the server, or this is the
 *   first start that keeps {@link PermissionRecord}) of a permission with {@code keepAccess}: every role holding one of
 *   its {@code keepAccessFrom} server permissions (by default Read Content or Schedule Content; CWBA-1191), so nobody
 *   loses what they could do, and its {@code defaultRoles}. Recorded with the reason {@code upgrade-seed}; each role's
 *   audit line names the permission it held. Any other permission gets only its {@code defaultRoles} then (reason
 *   {@code default-roles}, CWBA-1116), and none means administrators only.</li>
 *   <li><b>Administrators only</b> (CWBA-1192): a permission whose {@code defaultRoles} is empty goes to no role, on a
 *   first install and on an upgrade alike, so a plugin can add a permission for administrators later without every
 *   role that could use content getting it. Recorded with the reason {@code admins-only}; an administrator gives it to
 *   roles by hand.</li>
 *   <li>An id already recorded is never seeded again: a reinstall, or turning the plugin off and on, adds nothing,
 *   and a binding an administrator took away stays away. The immutable roles (Administrator) hold every permission
 *   already.</li>
 *   <li>A plugin renamed with {@code replaces} takes over the ids kept for its old id, with their assignments.</li>
 * </ul>
 */
public final class PermissionSeeder {

  private static final Logger log = LoggerFactory.getLogger( PermissionSeeder.class );

  /**
   * The content permissions whose holders get a plugin's new permission on an upgrade when it names no keepAccessFrom
   * (the same as {@code Manifest.Permission.CONTENT_USE}).
   */
  public static final Set<String> CONTENT_USE = Set.of( "org.pentaho.repository.read", "org.pentaho.scheduler.execute" );

  /** The role bindings, as far as seeding needs them. */
  public interface Bindings {
    /** Every role that exists. */
    Set<String> roles();

    /** The roles whose bindings can't change (they hold every permission). */
    Set<String> immutable();

    /** Every role's bound permissions. */
    Map<String, List<String>> bound();

    /** Replaces a role's bound permissions. */
    void set( String role, List<String> permissions );
  }

  /** What one run did: bindings given and roles skipped ("id -> role"), bindings taken away, ids moved. */
  public record Result( List<String> given, List<String> skipped, List<String> taken, List<String> moved ) {
  }

  private PermissionSeeder() {
  }

  /**
   * @param published the plugin permissions published now, by the registrar
   * @param present   the manifests of the plugins that loaded at this start
   */
  public static Result run( Path system, Collection<PluginPermissionAction> published, Collection<Manifest> present,
                            Bindings bindings, Clock clock ) throws IOException {
    PermissionRecord record = new PermissionRecord( new PluginManagerFolders( system ).root() );
    boolean firstStart = !record.read().exists();
    String now = Instant.now( clock ).toString();
    List<String> given = new ArrayList<>();
    List<String> skipped = new ArrayList<>();
    List<String> taken = new ArrayList<>();
    List<String> moved = new ArrayList<>();

    // remove with data: out of every role first, then out of the file, so the id is free again
    for ( PermissionRecord.Entry e : record.permissions().values() ) {
      if ( !e.forget() ) {
        continue;
      }
      for ( Map.Entry<String, List<String>> r : bindings.bound().entrySet() ) {
        if ( r.getValue() != null && r.getValue().contains( e.id() ) && !bindings.immutable().contains( r.getKey() ) ) {
          List<String> keep = new ArrayList<>( r.getValue() );
          keep.remove( e.id() );
          bindings.set( r.getKey(), keep );
          taken.add( e.id() + " -> " + r.getKey() );
          UserRoleDaoService.auditSecurity( "role " + r.getKey(), "permission " + e.id() + " taken away: plugin "
            + e.plugin() + " was removed with its data" );
        }
      }
      record.forget( e.id() );
    }

    // a renamed plugin takes over what was kept for its old ids: only from the same publisher, and only once the old
    // plugin is gone (staging checks this too; this holds for a plugin put in place some other way)
    java.util.Set<String> loadedIds = present.stream().map( Manifest::id ).collect( java.util.stream.Collectors.toSet() );
    for ( Manifest m : present ) {
      String signer = PluginPermissions.signedBy( system, m.id() );
      for ( String old : m.replaces() ) {
        String oldSigner = record.signer( old );
        if ( loadedIds.contains( old ) || signer == null || !signer.equals( oldSigner ) ) {
          if ( record.read().plugins().containsKey( old ) ) {
            log.error( "Plugin Manager: {} replaces {}, but {}; nothing passes to it", m.id(), old,
              loadedIds.contains( old ) ? old + " is still loaded" : "they weren't signed with the same key" );
          }
          continue;
        }
        List<String> ids = record.move( old, m.id() );
        if ( !ids.isEmpty() ) {
          ids.forEach( id -> moved.add( id + ": " + old + " -> " + m.id() ) );
          UserRoleDaoService.auditSecurity( "plugin " + m.id(), "permissions handed over from plugin " + old
            + " (publisher key " + signer + "): " + String.join( ", ", ids ) );
        }
      }
    }

    PermissionRecord.Content c = record.read();
    Set<String> knownBefore = firstStart
      ? present.stream().map( Manifest::id ).collect( java.util.stream.Collectors.toSet() )
      : c.plugins().keySet();
    Set<String> roles = bindings.roles();
    for ( PluginPermissionAction a : published ) {
      String id = a.getName();
      if ( c.permissions().containsKey( id ) ) {
        continue;
      }
      // a plugin that ships with the server was usable before its manifest named a permission (CWBA-1115): on a
      // server that had it before the record knew it, a first-install seed would take it away from everyone but the
      // default roles, which often don't exist
      boolean seenBefore = knownBefore.contains( a.getPluginId() ) || PluginPermissions.builtIn( system, a.getPluginId() );
      // CWBA-1116: only a permission that says so (keepAccess) goes to everyone who could use content; any other one,
      // such as an administration permission, gets its default roles also on an upgrade or for a built-in plugin
      boolean upgrade = seenBefore && a.getPermission().keepAccess();
      // CWBA-1192: no default role means administrators only, also on an upgrade
      List<String> defaults = a.getPermission().defaultRoles();
      boolean adminsOnly = defaults == null || defaults.isEmpty();
      List<String> to = new ArrayList<>();
      List<String> missing = new ArrayList<>();
      Map<String, List<String>> bound = bindings.bound();
      List<String> targets;
      // role -> the server permission it held that keeps it access (keepAccessFrom, default Read Content or Schedule
      // Content; CWBA-1191)
      Map<String, String> keptBy = new java.util.HashMap<>();
      if ( upgrade ) {
        List<String> from = a.getPermission().keptFrom();
        bound.forEach( ( role, ps ) -> {
          if ( ps != null ) {
            from.stream().filter( ps::contains ).findFirst().ifPresent( f -> keptBy.put( role, f ) );
          }
        } );
        // CWBA-1116: and the default roles too, so a role made for this plugin (e.g. Report Author, without Read
        // Content on a stock server) doesn't lose it on the upgrade
        java.util.TreeSet<String> union = new java.util.TreeSet<>( keptBy.keySet() );
        if ( !adminsOnly ) {
          union.addAll( defaults );
        }
        targets = new ArrayList<>( union );
      } else if ( adminsOnly ) {
        targets = List.of();
        UserRoleDaoService.auditSecurity( "plugin " + a.getPluginId(), "permission " + id
          + " kept for administrators: it names no default role" );
      } else {
        targets = a.getPermission().defaultRoles();
      }
      for ( String role : targets ) {
        if ( bindings.immutable().contains( role ) ) {
          continue;
        }
        if ( !roles.contains( role ) ) {
          missing.add( role );
          skipped.add( id + " -> " + role );
          log.warn( "Plugin Manager: {} names the role {} for its permission {}, and there is no such role; it is "
            + "not created", a.getPluginId(), role, id );
          continue;
        }
        List<String> held = new ArrayList<>( bound.getOrDefault( role, List.of() ) );
        if ( !held.contains( id ) ) {
          held.add( id );
          bindings.set( role, held );
          UserRoleDaoService.auditSecurity( "role " + role, "permission " + id + " given by plugin " + a.getPluginId()
            + ( keptBy.containsKey( role ) ? " (upgrade-seed: the role held " + keptBy.get( role ) + ")"
              : seenBefore ? " (default role)" : " (first install)" ) );
        }
        to.add( role );
        given.add( id + " -> " + role );
      }
      String reason = upgrade ? PermissionRecord.UPGRADE_SEED
        : adminsOnly ? PermissionRecord.ADMINS_ONLY
        : seenBefore ? PermissionRecord.DEFAULT_ROLES
        : PermissionRecord.FIRST_INSTALL;
      record.put( new PermissionRecord.Entry( id, a.getPluginId(), now, reason, List.copyOf( to ),
        List.copyOf( missing ), false ) );
    }

    // last, so a plugin new at this start counts as known only from the next start
    List<String> presentIds = present.stream().map( Manifest::id ).toList();
    record.seen( presentIds, now, PluginPermissions.signers( system, presentIds ) );
    return new Result( List.copyOf( given ), List.copyOf( skipped ), List.copyOf( taken ), List.copyOf( moved ) );
  }
}
