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
 *   <li><b>Upgrade</b> (the plugin was here before its permission existed, or this is the first start that keeps
 *   {@link PermissionRecord}): every role holding Read Content or Schedule Content, so nobody loses what they could
 *   do. Audited with the reason {@code upgrade-seed}.</li>
 *   <li>An id already recorded is never seeded again: a reinstall, or turning the plugin off and on, adds nothing,
 *   and a binding an administrator took away stays away. The immutable roles (Administrator) hold every permission
 *   already.</li>
 *   <li>A plugin renamed with {@code replaces} takes over the ids kept for its old id, with their assignments.</li>
 * </ul>
 */
public final class PermissionSeeder {

  private static final Logger log = LoggerFactory.getLogger( PermissionSeeder.class );

  /** The content permissions whose holders get a plugin's new permission on an upgrade. */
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

    // a renamed plugin takes over what was kept for its old ids
    for ( Manifest m : present ) {
      for ( String old : m.replaces() ) {
        for ( String id : record.move( old, m.id() ) ) {
          moved.add( id + ": " + old + " -> " + m.id() );
          UserRoleDaoService.auditSecurity( "permission " + id, "passed from plugin " + old + " to " + m.id()
            + ", which replaces it" );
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
      boolean upgrade = knownBefore.contains( a.getPluginId() );
      List<String> to = new ArrayList<>();
      List<String> missing = new ArrayList<>();
      Map<String, List<String>> bound = bindings.bound();
      List<String> targets;
      if ( upgrade ) {
        targets = new ArrayList<>();
        bound.forEach( ( role, ps ) -> {
          if ( ps != null && ps.stream().anyMatch( CONTENT_USE::contains ) ) {
            targets.add( role );
          }
        } );
        targets.sort( null );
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
            + ( upgrade ? " (upgrade-seed: the role could use content before)" : " (first install)" ) );
        }
        to.add( role );
        given.add( id + " -> " + role );
      }
      record.put( new PermissionRecord.Entry( id, a.getPluginId(), now,
        upgrade ? PermissionRecord.UPGRADE_SEED : PermissionRecord.FIRST_INSTALL, List.copyOf( to ),
        List.copyOf( missing ), false ) );
    }

    // last, so a plugin new at this start counts as known only from the next start
    record.seen( present.stream().map( Manifest::id ).toList(), now );
    return new Result( List.copyOf( given ), List.copyOf( skipped ), List.copyOf( taken ), List.copyOf( moved ) );
  }
}
