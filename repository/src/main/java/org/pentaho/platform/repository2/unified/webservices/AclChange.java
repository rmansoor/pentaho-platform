/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.webservices;

import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** What changed in a file's sharing, in words, for the audit trail (CWBA-1020 b). */
final class AclChange {

  private AclChange() {
  }

  static String describe( RepositoryFileAcl before, RepositoryFileAcl after ) {
    if ( after == null ) {
      return null;
    }
    List<String> parts = new ArrayList<>();
    String ownerBefore = before == null || before.getOwner() == null ? null : before.getOwner().getName();
    String ownerAfter = after.getOwner() == null ? null : after.getOwner().getName();
    if ( !Objects.equals( ownerBefore, ownerAfter ) ) {
      parts.add( "owner " + ( ownerBefore == null ? "none" : ownerBefore ) + " → " + ownerAfter );
    }
    if ( before == null || before.isEntriesInheriting() != after.isEntriesInheriting() ) {
      parts.add( after.isEntriesInheriting() ? "inherits from its folder" : "no longer inherits from its folder" );
    }
    Map<String, String> was = entries( before );
    Map<String, String> now = entries( after );
    for ( Map.Entry<String, String> e : now.entrySet() ) {
      String old = was.get( e.getKey() );
      if ( old == null ) {
        parts.add( "added " + e.getKey() + " (" + e.getValue() + ")" );
      } else if ( !old.equals( e.getValue() ) ) {
        parts.add( "changed " + e.getKey() + ": " + old + " → " + e.getValue() );
      }
    }
    for ( String name : was.keySet() ) {
      if ( !now.containsKey( name ) ) {
        parts.add( "removed " + name );
      }
    }
    return parts.isEmpty() ? "no change" : String.join( "; ", parts );
  }

  private static Map<String, String> entries( RepositoryFileAcl acl ) {
    Map<String, String> out = new LinkedHashMap<>();
    if ( acl == null || acl.getAces() == null ) {
      return out;
    }
    for ( RepositoryFileAce ace : acl.getAces() ) {
      if ( ace.getSid() != null ) {
        out.merge( ace.getSid().getName(), permissions( ace.getPermissions() ), ( a, b ) -> a + ", " + b );
      }
    }
    return out;
  }

  private static String permissions( EnumSet<RepositoryFilePermission> permissions ) {
    if ( permissions == null || permissions.isEmpty() ) {
      return "none";
    }
    if ( permissions.contains( RepositoryFilePermission.ALL ) ) {
      return "all";
    }
    return permissions.stream().map( p -> p.name().toLowerCase( Locale.ROOT ).replace( '_', ' ' ) )
      .collect( Collectors.joining( ", " ) );
  }
}
