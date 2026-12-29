/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** A system folder with plugins for the permission tests (CWBA-1114). */
final class TestSystem {

  final Path system;

  TestSystem( Path system ) {
    this.system = system;
  }

  /** {"id": "x", "defaultRoles": [...]} entries for a manifest's permissions. */
  static String permission( String id, String... defaultRoles ) {
    return "{\"id\":\"" + id + "\",\"name\":\"Permission " + id + "\",\"defaultRoles\":["
      + List.of( defaultRoles ).stream().map( r -> "\"" + r + "\"" ).collect( Collectors.joining( "," ) ) + "]}";
  }

  /** A permission that keeps existing access (keepAccess, CWBA-1116): on an upgrade it goes to whoever used content. */
  static String kept( String id, String... defaultRoles ) {
    String p = permission( id, defaultRoles );
    return p.substring( 0, p.length() - 1 ) + ",\"keepAccess\":true}";
  }

  static String manifest( String id, String extra, String... permissions ) {
    return "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"Plugin " + id + "\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"}" + ( extra == null ? "" : "," + extra )
      + ",\"permissions\":[" + String.join( ",", permissions ) + "]}";
  }

  /** A plugin the Plugin Manager installed: its manifest under .plugin-manager/installed/, its folder in system/. */
  TestSystem installed( String id, String manifest ) throws IOException {
    Path m = system.resolve( ".plugin-manager/installed/" + id + "/helix-plugin.json" );
    Files.createDirectories( m.getParent() );
    Files.writeString( m, manifest );
    return folder( id );
  }

  /** A built-in plugin: its manifest in its own folder in system/. */
  TestSystem builtIn( String id, String manifest ) throws IOException {
    folder( id );
    Files.writeString( system.resolve( id ).resolve( "helix-plugin.json" ), manifest );
    return this;
  }

  TestSystem folder( String id ) throws IOException {
    Files.createDirectories( system.resolve( id ) );
    Files.writeString( system.resolve( id ).resolve( "plugin.xml" ), "<plugin name=\"" + id + "\" title=\"" + id + "\"/>" );
    return this;
  }

  /** Records in state.json, as the Plugin Manager does, that the plugin's package was signed with {@code key}. */
  TestSystem signed( String id, String key ) throws IOException {
    Path state = system.resolve( ".plugin-manager/state.json" );
    com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
    com.fasterxml.jackson.databind.node.ObjectNode root = Files.isRegularFile( state )
      ? (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree( state.toFile() ) : json.createObjectNode();
    root.with( "plugins" ).with( id ).put( "signedBy", key );
    Files.createDirectories( state.getParent() );
    json.writeValue( state.toFile(), root );
    return this;
  }

  /** A removal waiting for the next start. */
  TestSystem removalStaged( String id ) throws IOException {
    Path change = system.resolve( ".plugin-manager/pending/" + id + ".json" );
    Files.createDirectories( change.getParent() );
    Files.writeString( change, "{\"action\":\"remove\",\"removeData\":false}" );
    return this;
  }

  PermissionRecord record() {
    return new PermissionRecord( system.resolve( ".plugin-manager" ) );
  }
}
